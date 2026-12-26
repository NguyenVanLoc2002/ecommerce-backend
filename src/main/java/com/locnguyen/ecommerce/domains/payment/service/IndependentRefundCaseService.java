package com.locnguyen.ecommerce.domains.payment.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.payment.dto.IndependentRefundModels.*;
import com.locnguyen.ecommerce.domains.payment.dto.RefundRequest;
import com.locnguyen.ecommerce.domains.payment.enums.RefundStatus;
import com.locnguyen.ecommerce.domains.payment.repository.IndependentRefundCaseRepository;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.permission.PermissionModel.Account;
import com.locnguyen.ecommerce.domains.user.permission.service.EffectivePermissions;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class IndependentRefundCaseService {
    private static final String PREFIX = "payment.refund.cases.";
    private final IndependentRefundCaseRepository repository;
    private final PaymentRefundService refunds;
    private final EffectivePermissions permissions;
    private final ObjectMapper json;

    @Value("${app.payment.independent-refunds.enabled:false}")
    private boolean appEnabled;

    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public Capabilities capabilities() {
        return actor().map(this::capabilities).orElse(new Capabilities(enabled(false),false,false,false,false,false));
    }

    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public PagedResponse<Case> list(State state, UUID paymentId, int page, int size) {
        Account actor = require("read");
        Capabilities caps = capabilities(actor);
        return PagedResponse.of(repository.list(state,paymentId,page(page,size))).map(row -> row.view().withActions(actions(row.view(),actor,caps)));
    }

    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public Case detail(UUID id) {
        Account account = require("read");
        return present(load(id).view(), account);
    }

    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public PagedResponse<History> history(UUID id, int page, int size) {
        require("read");
        load(id);
        return PagedResponse.of(repository.history(id,page(page,size)));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Eligibility eligibility(UUID id) {
        require("read");
        var value = refunds.independentSnapshot(id).eligibility();
        if (enabled(false)) return value;
        return new Eligibility(value.paymentId(),value.paymentCode(),value.orderId(),value.orderCode(),
                value.amount(),value.heldAmount(),value.refundedAmount(),value.remainingAmount(),value.currency(),
                value.settlementCurrency(),false,"FLAG_OFF",value.collectionEvidenceId());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Case create(Create input) {
        permissions.lockStaffWrites();
        Account actor = require("request");
        requireAppEnabled();
        if (input == null || input.paymentId() == null || input.reasonCategory() == null) throw invalid();
        Create command = new Create(input.paymentId(),money(input.amount()),input.reasonCategory(),reason(input.reason()),
                key(input.idempotencyKey()));
        String hash = hash("create",command);
        Optional<Case> replay = replay(actor,command.idempotencyKey(),hash);
        if (replay.isPresent()) {
            requireEnabled(false);
            return replay.get();
        }
        Snapshot snapshot = refunds.independentSnapshot(command.paymentId());
        requireEnabled(true);
        if (!snapshot.eligibility().eligible()) {
            throw new AppException(ErrorCode.CONFLICT, snapshot.eligibility().reason());
        }
        if (command.amount().compareTo(snapshot.eligibility().remainingAmount()) > 0) {
            throw new AppException(ErrorCode.PAYMENT_REFUND_AMOUNT_EXCEEDED);
        }
        if (!categoryMatches(command.reasonCategory(),snapshot)) throw invalid();
        if (snapshot.providerCurrency()!=null && !"VND".equals(snapshot.providerCurrency())) {
            try {
                BigDecimal actual = command.amount().divide(snapshot.exchangeRate(),2,RoundingMode.UNNECESSARY);
                if (actual.signum()<=0 || actual.compareTo(snapshot.providerAmount())>0) throw invalid();
            } catch (ArithmeticException ex) {
                throw new AppException(ErrorCode.CONFLICT,"Refund cannot be represented exactly in original provider currency");
            }
        }
        UUID id = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now();
        repository.create(id,actor.id(),command,snapshot,now,Instant.now().toString());
        var reserved = refunds.reserveIndependentRefund(command.paymentId(),
                new RefundRequest(command.amount(), command.reason(), null),id);
        repository.bind(id,reserved.id());
        repository.history(id,0,actor.id(),"create",command.reason(),null,State.REQUESTED,null,now);
        return recordReceipt(id,actor,command.idempotencyKey(),hash);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Case mutate(UUID id, String action, Command input) {
        permissions.lockStaffWrites();
        String needed = permission(action);
        Account actor = require(needed);
        requireAppEnabled();
        if (input == null || input.writeVersion() == null || !input.writeVersion().matches("0|[1-9][0-9]{0,17}")) throw invalid();
        Command command = normalize(action,input);
        String hash = hash(action+":"+id,command);
        Optional<Case> replay = replay(actor,command.idempotencyKey(),hash);
        if (replay.isPresent()) {
            requireEnabled(false);
            return replay.get();
        }
        // Load payment identity, then take existing Order -> Payment lock and gate row.
        // Reload case after those locks; revision CAS and state are authoritative.
        Row first = load(id);
        Snapshot snapshot = refunds.independentSnapshot(first.view().paymentId());
        requireEnabled(true);
        Row row = load(id);
        Case before = row.view();
        if (!command.writeVersion().equals(before.writeVersion())) throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        if ("verify".equals(action) && before.state()==State.VERIFY_PENDING
                && !actor.id().equals(before.executorId()) && (!completeEvidence(before) || !chronologyValid(before))) {
            throw new AppException(ErrorCode.CONFLICT, "Stored transfer provenance or financial chronology incomplete or contradictory");
        }
        if (!actions(before,actor,capabilities(actor)).contains(action)) {
            if (!validState(action,before.state())) throw new AppException(ErrorCode.CONFLICT, "Refund case state changed");
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        State next;
        UUID checker=before.checkerId(), executor=before.executorId(), verifier=before.verifierId();
        Command evidence=null;
        String historyEvidence=null;
        LocalDateTime now=LocalDateTime.now();
        String verifiedAt="verify".equals(action) ? Instant.now().toString() : null;
        String recordedAt="submit-evidence".equals(action) ? Instant.now().toString() : null;
        String approvedAt=null;
        switch (action) {
            case "approve" -> { requireCollection(row,snapshot); next=State.APPROVED; checker=actor.id(); approvedAt=Instant.now().toString(); }
            case "reject" -> { next=State.CANCELLED; checker=actor.id(); }
            case "cancel" -> next=State.CANCELLED;
            case "begin" -> {
                requireCollection(row,snapshot);
                next=State.EXECUTING;
                executor=actor.id();
            }
            case "mark-unknown" -> next=State.UNKNOWN;
            case "submit-evidence" -> {
                requireCollection(row,snapshot);
                validateEvidence(row,command);
                next=State.VERIFY_PENDING;
                evidence=command;
                historyEvidence=command.evidenceRef();
            }
            case "verify" -> {
                requireCollection(row,snapshot);
                // Exact revision contains immutable submitted transfer fields. Verifier cannot
                // replace them in this request; proof and settlement canonical identity are frozen.
                if (!completeEvidence(before)) throw new AppException(ErrorCode.CONFLICT, "Stored transfer provenance incomplete");
                validateEvidence(row,new Command(before.writeVersion(),command.idempotencyKey(),command.reason(),
                        before.settlementAccount(),before.settlementReference(),before.settlementCurrency(),
                        before.settlementAmount(),before.evidenceRef(),"SINGLE_TRANSFER",true,null,
                        before.evidenceSource(),before.actualTransferAt(),true));
                String referenceKey=before.settlementReference().toLowerCase(Locale.ROOT);
                String identity=digest(before.settlementAccount().toLowerCase(Locale.ROOT)+"\n"
                        +before.settlementCurrency()+"\n"+referenceKey);
                repository.claimSettlement(before,actor.id(),identity,referenceKey,now,verifiedAt);
                next=State.SETTLED;
                verifier=actor.id();
                historyEvidence=before.evidenceRef();
            }
            case "release" -> {
                if (Objects.equals(command.evidenceRef(),before.evidenceRef())) throw invalid();
                // Release requires explicitly recorded independent proof of no debit. The
                // immutable settlement registry is never updated or removed by release.
                next=State.CANCELLED;
                verifier=actor.id();
                historyEvidence=command.evidenceRef();
            }
            default -> throw invalid();
        }

        repository.transition(before,next,checker,executor,verifier,evidence,now,recordedAt,verifiedAt,approvedAt,
                "verify".equals(action) ? command.confirmedCollectionBeforeTransfer() : null);
        if (next == State.EXECUTING) {
            refunds.changeIndependentReservation(before.paymentId(),before.refundId(),id,RefundStatus.PROCESSING);
        } else if (next == State.CANCELLED) {
            refunds.changeIndependentReservation(before.paymentId(),before.refundId(),id,RefundStatus.CANCELLED);
        } else if (next == State.SETTLED) {
            refunds.settleIndependentRefund(before.paymentId(),before.refundId(),id,before.settlementReference());
        }
        repository.history(id,Long.parseLong(before.writeVersion())+1,actor.id(),action,command.reason(),
                before.state(),next,historyEvidence,now);
        return recordReceipt(id,actor,command.idempotencyKey(),hash);
    }

    private static boolean categoryMatches(ReasonCategory category, Snapshot snapshot) {
        return switch (category) {
            case PREPAID_CANCELLED -> "ONLINE".equals(snapshot.method()) && "CANCELLED".equals(snapshot.orderState());
            case PREPAID_ERROR -> "ONLINE".equals(snapshot.method());
            case COD_PAID -> "COD".equals(snapshot.method());
        };
    }

    private void requireCollection(Row row, Snapshot snapshot) {
        if ("CURRENCY_EVIDENCE_REQUIRED".equals(snapshot.eligibility().reason())
                || "COLLECTION_EVIDENCE_REQUIRED".equals(snapshot.eligibility().reason())
                || !Objects.equals(row.collectionEvidenceId(),snapshot.eligibility().collectionEvidenceId())
                || !Objects.equals(row.providerCurrency(),snapshot.providerCurrency())
                || !sameMoney(row.providerAmount(),snapshot.providerAmount())
                || !sameMoney(row.exchangeRate(),snapshot.exchangeRate())
                || !categoryMatches(row.view().reasonCategory(),snapshot)
                || snapshot.eligibility().heldAmount().add(snapshot.eligibility().refundedAmount())
                        .compareTo(snapshot.eligibility().amount()) > 0) {
            throw new AppException(ErrorCode.CONFLICT,"Collection or currency evidence changed; reconciliation required");
        }
    }

    private static boolean sameMoney(BigDecimal one, BigDecimal two) {
        return one == null ? two == null : two != null && one.compareTo(two)==0;
    }

    private static void validateEvidence(Row row, Command c) {
        String expected = row.providerCurrency() == null ? "VND" : row.providerCurrency();
        if (!expected.equals(c.settlementCurrency()) || c.settlementAmount() == null) throw invalid();
        evidenceSource(c.evidenceSource());
        transferAt(c.actualTransferAt());
        BigDecimal canonical = row.view().amount();
        BigDecimal actual = money(c.settlementAmount());
        if ("VND".equals(expected)) {
            if (canonical.compareTo(actual)!=0) throw invalid();
        } else if (row.exchangeRate()==null || row.exchangeRate().signum()<=0 || row.providerAmount()==null
                || actual.compareTo(row.providerAmount())>0
                || actual.multiply(row.exchangeRate()).compareTo(canonical)!=0) {
            throw new AppException(ErrorCode.CONFLICT,"Original provider currency/rate evidence does not exactly reconcile");
        }
    }

    private static Command normalize(String action, Command input) {
        String why=reason(input.reason()), id=key(input.idempotencyKey());
        if ("submit-evidence".equals(action)) {
            if (!"SINGLE_TRANSFER".equals(input.evidenceKind()) || input.confirmedSingleTransfer()!=null
                    || input.confirmedNoDebit()!=null || input.confirmedCollectionBeforeTransfer()!=null) throw invalid();
            return new Command(input.writeVersion(),id,why,
                    alias(input.settlementAccount()),reference(input.settlementReference()),
                    currency(input.settlementCurrency()),money(input.settlementAmount()),evidence(input.evidenceRef()),"SINGLE_TRANSFER",null,null,
                    evidenceSource(input.evidenceSource()),transferAt(input.actualTransferAt()),null);
        }
        if (input.settlementAccount()!=null || input.settlementReference()!=null || input.settlementCurrency()!=null
                || input.settlementAmount()!=null || input.evidenceSource()!=null || input.actualTransferAt()!=null) throw invalid();
        if ("release".equals(action)) {
            if (!Boolean.TRUE.equals(input.confirmedNoDebit()) || input.evidenceKind()!=null
                    || input.confirmedSingleTransfer()!=null || input.confirmedCollectionBeforeTransfer()!=null) throw invalid();
            return new Command(input.writeVersion(),id,why,null,null,null,null,evidence(input.evidenceRef()),null,null,true,null,null,null);
        }
        if ("verify".equals(action)) {
            if (!Boolean.TRUE.equals(input.confirmedSingleTransfer()) || input.evidenceKind()!=null
                    || input.confirmedNoDebit()!=null || input.evidenceRef()!=null || !Boolean.TRUE.equals(input.confirmedCollectionBeforeTransfer())) throw invalid();
            return new Command(input.writeVersion(),id,why,null,null,null,null,null,null,true,null,null,null,true);
        }
        if (input.evidenceRef()!=null || input.evidenceKind()!=null || input.confirmedSingleTransfer()!=null
                || input.confirmedNoDebit()!=null) throw invalid();
        return new Command(input.writeVersion(),id,why,null,null,null,null,null,null,null,null,null,null,null);
    }

    private static boolean chronologyValid(Case c) {
        return "DOCUMENTARY_CONFIRMATION_REQUIRED".equals(c.chronologyStatus());
    }

    private static boolean completeEvidence(Case c) {
        return c.evidenceSource()!=null && c.actualTransferAt()!=null && c.evidenceRecordedAt()!=null
                && c.evidenceRevision()!=null && c.evidenceRevision().equals(c.writeVersion());
    }

    private static String evidenceSource(String value) {
        if (!List.of("BANK_TRANSFER_RECEIPT","PROVIDER_TRANSACTION_RECORD","SIGNED_INTERNAL_COD_RECEIPT").contains(value == null ? "" : value)) throw invalid();
        return value;
    }

    // Preserve the explicit source offset; no server/browser timezone inference.
    private static String transferAt(String value) {
        if (value==null || !value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]{1,9})?(Z|[+-][0-9]{2}:[0-9]{2})")
                || value.endsWith("-00:00")) throw invalid();
        try {
            if (OffsetDateTime.parse(value).toInstant().isAfter(Instant.now())) throw invalid();
        } catch (DateTimeParseException ex) { throw invalid(); }
        return value;
    }

    private static String alias(String value) {
        if (value == null || !value.matches("[A-Za-z][A-Za-z0-9_.-]{2,99}")) throw invalid();
        return value;
    }
    private static String reference(String value) {
        if (value == null || !value.matches("[A-Za-z0-9][A-Za-z0-9_.-]{2,99}")) throw invalid();
        // Single actual transfer reference only; no grouped/raw batch claims.
        return value;
    }
    private static String evidence(String value) {
        if (value == null || !value.matches("[A-Za-z][A-Za-z0-9_.:/-]{2,199}") || value.contains("://")) throw invalid();
        return value;
    }
    private static String currency(String value) {
        if (value == null || !value.matches("[A-Z]{3}")) throw invalid();
        return value;
    }
    private static BigDecimal money(BigDecimal value) {
        if (value == null || value.signum()<=0) throw invalid();
        try {
            BigDecimal normalized=value.setScale(2,RoundingMode.UNNECESSARY);
            if (normalized.precision()>18) throw invalid();
            return normalized;
        } catch (ArithmeticException ex) { throw invalid(); }
    }
    private static String reason(String value) {
        if (value == null || value.isBlank() || value.strip().length()>500) throw invalid();
        return value.strip();
    }
    private static String key(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_.:-]{1,100}")) throw invalid();
        return value;
    }

    private Case recordReceipt(UUID id, Account actor, String key, String hash) {
        Case receipt=load(id).view();
        repository.replay(actor.id(),key,hash,receipt.withActions(List.of()));
        return present(receipt,actor);
    }
    private Optional<Case> replay(Account actor, String key, String hash) {
        return repository.replay(actor.id(),key).map(value -> {
            if (!value.hash().equals(hash)) throw new AppException(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
            return value.receipt();
        });
    }
    private String hash(String action,Object payload) {
        try { return digest(action+"\n"+json.writeValueAsString(payload)); }
        catch (JsonProcessingException ex) { throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR,ex); }
    }
    private static String digest(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch(NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }

    private Case present(Case view, Account actor) { return view.withActions(actions(view,actor,capabilities(actor))); }
    private List<String> actions(Case c, Account actor, Capabilities caps) {
        if (!caps.enabled()) return List.of();
        List<String> actions=new ArrayList<>();
        UUID id=actor.id();
        boolean maker=id.equals(c.makerId()), executor=id.equals(c.executorId());
        if (c.state()==State.REQUESTED && !maker && caps.canApprove()) {
            actions.add("approve"); actions.add("reject");
        }
        if ((c.state()==State.REQUESTED || c.state()==State.APPROVED) && maker && caps.canRequest()) actions.add("cancel");
        if (c.state()==State.APPROVED && caps.canExecute()) actions.add("begin");
        if (executor && caps.canExecute()) {
            if (c.state()==State.EXECUTING) actions.add("mark-unknown");
            if (c.state()==State.EXECUTING || c.state()==State.UNKNOWN) actions.add("submit-evidence");
        }
        if (!executor && caps.canVerify()) {
            if (c.state()==State.VERIFY_PENDING && completeEvidence(c) && chronologyValid(c)) actions.add("verify");
            if (c.state()==State.UNKNOWN || c.state()==State.VERIFY_PENDING) actions.add("release");
        }
        return List.copyOf(actions);
    }
    private static boolean validState(String action,State state) {
        return switch(action) {
            case "approve","reject" -> state==State.REQUESTED;
            case "cancel" -> state==State.REQUESTED || state==State.APPROVED;
            case "begin" -> state==State.APPROVED;
            case "mark-unknown" -> state==State.EXECUTING;
            case "submit-evidence" -> state==State.EXECUTING || state==State.UNKNOWN;
            case "verify" -> state==State.VERIFY_PENDING;
            case "release" -> state==State.UNKNOWN || state==State.VERIFY_PENDING;
            default -> false;
        };
    }
    private static String permission(String action) {
        return switch(action) {
            case "approve","reject" -> "approve";
            case "begin","mark-unknown","submit-evidence" -> "execute";
            case "verify","release" -> "verify";
            case "cancel" -> "request";
            default -> throw invalid();
        };
    }
    private Optional<Account> actor() {
        if (!SecurityUtils.hasAuthority("staff-session")) return Optional.empty();
        return SecurityUtils.getCurrentUsername().flatMap(permissions::activeAccount).filter(a -> !a.roles().contains(RoleName.CUSTOMER))
                .filter(a -> a.roles().stream().anyMatch(role -> (role==RoleName.ADMIN || role==RoleName.SUPER_ADMIN)
                        && SecurityUtils.hasRole(role.name())));
    }
    private Account require(String code) {
        return actor().filter(a -> allows(a,"read") && allows(a,code))
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }
    private boolean allows(Account account,String code) { return permissions.allowsGlobal(account,PREFIX+code); }
    private Capabilities capabilities(Account actor) {
        boolean read=allows(actor,"read");
        boolean enabled=enabled(false);
        return new Capabilities(enabled,read,read && enabled && allows(actor,"request"),
                read && enabled && allows(actor,"approve"),read && enabled && allows(actor,"execute"),
                read && enabled && allows(actor,"verify"));
    }
    private boolean enabled(boolean lock) { return appEnabled && repository.enabled(lock); }
    private void requireAppEnabled() {
        if (!appEnabled) throw new AppException(ErrorCode.CONFLICT,"Independent refund feature OFF");
    }
    private void requireEnabled(boolean lock) {
        if (!enabled(lock)) throw new AppException(ErrorCode.CONFLICT,"Independent refund database writer fence OFF");
    }
    private Row load(UUID id) {
        return repository.find(id).orElseThrow(() -> new AppException(ErrorCode.NOT_FOUND));
    }
    private static PageRequest page(int index,int size) {
        if (index<0 || size<1 || size>100) throw invalid();
        return PageRequest.of(index,size);
    }
    private static AppException invalid() { return new AppException(ErrorCode.BAD_REQUEST,"Invalid independent refund request or evidence"); }
}
