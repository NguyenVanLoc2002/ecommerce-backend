package com.locnguyen.ecommerce.domains.payment.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.domains.payment.dto.IndependentRefundModels.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class IndependentRefundCaseRepository {
    private static final String FROM = """
            FROM independent_refund_cases c JOIN payments p ON p.id=c.payment_id
            JOIN orders o ON o.id=p.order_id LEFT JOIN payment_refunds r ON r.id=c.refund_id
            """;
    private static final String SELECT = "SELECT c.*, p.payment_code, p.order_id, o.order_code, r.refund_code " + FROM;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public boolean enabled(boolean lock) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT enabled FROM independent_refund_control WHERE id=1" + (lock ? " FOR UPDATE" : ""), Boolean.class));
    }

    public Optional<Row> find(UUID id) {
        return jdbc.query(SELECT + " WHERE c.id=?", (rs, n) -> row(rs), id.toString()).stream().findFirst();
    }

    public PageImpl<Row> list(State state, UUID paymentId, PageRequest pageable) {
        var args = new ArrayList<>();
        var predicate = new StringBuilder(" WHERE 1=1");
        if (state != null) {
            predicate.append(" AND c.state=?");
            args.add(state.name());
        }
        if (paymentId != null) {
            predicate.append(" AND c.payment_id=?");
            args.add(paymentId.toString());
        }
        Long count = jdbc.queryForObject("SELECT COUNT(*) " + FROM + predicate, Long.class, args.toArray());
        args.add(pageable.getPageSize());
        args.add(pageable.getOffset());
        var data = jdbc.query(SELECT + predicate + " ORDER BY c.updated_at DESC,c.id DESC LIMIT ? OFFSET ?",
                (rs, n) -> row(rs), args.toArray());
        return new PageImpl<>(data, pageable, count == null ? 0 : count);
    }

    public void create(UUID id, UUID actorId, Create command, Snapshot snapshot, LocalDateTime now, String observedAt) {
        jdbc.update("""
                INSERT INTO independent_refund_cases
                  (id,payment_id,amount,currency,original_provider_currency,original_provider_amount,
                   original_exchange_rate,collection_evidence_id,reason_category,reason,state,revision,
                   maker_id,created_at,updated_at,collection_observed_at_utc)
                VALUES (?,?,?,?,?,?,?,?,?,?,'REQUESTED',0,?,?,?,?)
                """, id.toString(), command.paymentId().toString(), command.amount(), "VND",
                snapshot.providerCurrency(), snapshot.providerAmount(), snapshot.exchangeRate(),
                snapshot.eligibility().collectionEvidenceId().toString(), command.reasonCategory().name(),
                command.reason(), actorId.toString(), now, now, observedAt);
    }

    public void bind(UUID caseId, UUID refundId) {
        if (jdbc.update("UPDATE independent_refund_cases SET refund_id=? WHERE id=? AND refund_id IS NULL",
                refundId.toString(), caseId.toString()) != 1) {
            throw new AppException(ErrorCode.CONFLICT, "Refund reservation already bound");
        }
    }

    public void transition(Case before, State after, UUID checker, UUID executor, UUID verifier,
                           Command evidence, LocalDateTime now, String recordedAt, String verifiedAt, String approvedAt, Boolean confirmed) {
        int changed = jdbc.update("""
                UPDATE independent_refund_cases SET state=?, revision=revision+1,
                    checker_id=?,executor_id=?,verifier_id=?,
                    settlement_account=?,settlement_reference=?,settlement_currency=?,settlement_amount=?,evidence_ref=?,
                    evidence_source=?,actual_transfer_at=?,evidence_recorded_at=?,evidence_revision=?,verified_at_utc=?,
                    approved_at_utc=?,confirmed_collection_before_transfer=?,updated_at=?
                WHERE id=? AND revision=? AND state=?
                """, after.name(), str(checker), str(executor), str(verifier),
                evidence == null ? before.settlementAccount() : evidence.settlementAccount(),
                evidence == null ? before.settlementReference() : evidence.settlementReference(),
                evidence == null ? before.settlementCurrency() : evidence.settlementCurrency(),
                evidence == null ? before.settlementAmount() : evidence.settlementAmount(),
                evidence == null ? before.evidenceRef() : evidence.evidenceRef(),
                evidence == null ? before.evidenceSource() : evidence.evidenceSource(),
                evidence == null ? before.actualTransferAt() : evidence.actualTransferAt(),
                evidence == null ? before.evidenceRecordedAt() : recordedAt,
                evidence == null ? before.evidenceRevision() : Long.toString(Long.parseLong(before.writeVersion())+1),
                verifiedAt == null ? before.verifiedAt() : verifiedAt,
                approvedAt == null ? before.approvedAt() : approvedAt,
                confirmed == null ? before.confirmedCollectionBeforeTransfer() : confirmed, now, before.id().toString(),
                Long.parseLong(before.writeVersion()), before.state().name());
        if (changed != 1) throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
    }

    public void history(UUID id, long revision, UUID actor, String action, String reason,
                        State before, State after, String evidenceRef, LocalDateTime now) {
        jdbc.update("""
                INSERT INTO independent_refund_history(case_id,revision,actor_id,action,reason,before_state,
                    after_state,evidence_ref,created_at,evidence_source,actual_transfer_at,evidence_recorded_at,verified_at_utc,evidence_revision,collection_observed_at_utc,approved_at_utc,confirmed_collection_before_transfer)
                SELECT ?,?,?,?,?,?,?,?,?,evidence_source,actual_transfer_at,evidence_recorded_at,verified_at_utc,evidence_revision,collection_observed_at_utc,approved_at_utc,confirmed_collection_before_transfer
                FROM independent_refund_cases WHERE id=?
                """, id.toString(), revision, actor.toString(), action, reason,
                before == null ? null : before.name(), after.name(), evidenceRef, now,id.toString());
    }

    public PageImpl<History> history(UUID id, PageRequest pageable) {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM independent_refund_history WHERE case_id=?",
                Long.class, id.toString());
        var items = jdbc.query("""
                SELECT * FROM independent_refund_history WHERE case_id=?
                ORDER BY revision DESC LIMIT ? OFFSET ?
                """, (rs, n) -> new History(rs.getLong("revision"), uuid(rs,"actor_id"),rs.getString("action"),
                rs.getString("reason"), state(rs,"before_state"),state(rs,"after_state"),rs.getString("evidence_ref"),
                rs.getString("evidence_source"),rs.getString("actual_transfer_at"),rs.getString("evidence_recorded_at"),
                rs.getString("verified_at_utc"),rs.getString("evidence_revision"),rs.getString("collection_observed_at_utc"),rs.getString("approved_at_utc"),
                rs.getObject("confirmed_collection_before_transfer",Boolean.class),rs.getTimestamp("created_at").toLocalDateTime()),
                id.toString(), pageable.getPageSize(), pageable.getOffset());
        return new PageImpl<>(items,pageable,count == null ? 0 : count);
    }

    public Optional<Replay> replay(UUID actor, String key) {
        return jdbc.query("SELECT request_hash,receipt FROM independent_refund_replays WHERE actor_id=? AND idempotency_key=?",
                (rs,n) -> new Replay(rs.getString("request_hash"),decode(rs.getString("receipt"))),
                actor.toString(),key).stream().findFirst();
    }

    public void replay(UUID actor, String key, String hash, Case receipt) {
        jdbc.update("INSERT INTO independent_refund_replays(actor_id,idempotency_key,request_hash,case_id,receipt) VALUES(?,?,?,?,?)",
                actor.toString(),key,hash,receipt.id().toString(),encode(receipt));
    }

    // Gate row is held FOR UPDATE before this lookup and until settlement commits.
    // Legacy/Return writes use the same database trigger fence (including old binaries).
    public void claimSettlement(Case view, UUID actor, String identityHash, String referenceKey, LocalDateTime now, String verifiedAt) {
        Integer conflicting = jdbc.queryForObject("""
                SELECT COUNT(*) FROM payment_refunds WHERE independent_case_id IS NULL
                  AND (LOWER(TRIM(provider_refund_id))=? OR LOWER(TRIM(settlement_reference))=?
                       OR LOWER(TRIM(SUBSTRING_INDEX(settlement_reference,':',-1)))=?)
                """, Integer.class, referenceKey, referenceKey, referenceKey);
        if (conflicting != null && conflicting > 0) {
            throw new AppException(ErrorCode.CONFLICT, "Actual transfer reference conflicts with existing settlement evidence");
        }
        try {
            jdbc.update("""
                    INSERT INTO independent_refund_settlements(identity_hash,reference_key,case_id,refund_id,account_label,
                        currency,amount,evidence_ref,verified_by,verified_at,evidence_source,actual_transfer_at,
                        evidence_recorded_at,evidence_revision,verified_at_utc,collection_observed_at_utc,approved_at_utc,confirmed_collection_before_transfer) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """, identityHash,referenceKey,view.id().toString(),view.refundId().toString(),
                    view.settlementAccount(),view.settlementCurrency(),view.settlementAmount(),view.evidenceRef(),actor.toString(),now,view.evidenceSource(),view.actualTransferAt(),
                    view.evidenceRecordedAt(),view.evidenceRevision(),verifiedAt,view.collectionObservedAt(),view.approvedAt(),true);
        } catch (DuplicateKeyException ex) {
            throw new AppException(ErrorCode.CONFLICT, "Actual transfer has already been verified");
        }
    }

    private Row row(ResultSet rs) throws SQLException {
        Case view = new Case(uuid(rs,"id"),uuid(rs,"payment_id"),rs.getString("payment_code"),
                uuid(rs,"order_id"),rs.getString("order_code"),uuid(rs,"refund_id"),rs.getString("refund_code"),
                rs.getBigDecimal("amount"),rs.getString("currency").trim(),state(rs,"state"),
                Long.toString(rs.getLong("revision")),uuid(rs,"maker_id"),uuid(rs,"checker_id"),
                uuid(rs,"executor_id"),uuid(rs,"verifier_id"),ReasonCategory.valueOf(rs.getString("reason_category")),
                rs.getString("reason"),rs.getString("settlement_account"),rs.getString("settlement_reference"),
                rs.getString("settlement_currency"),rs.getBigDecimal("settlement_amount"),rs.getString("evidence_ref"),
                rs.getString("evidence_source"),rs.getString("actual_transfer_at"),rs.getString("evidence_recorded_at"),
                rs.getString("verified_at_utc"),rs.getString("evidence_revision"),rs.getString("collection_observed_at_utc"),rs.getString("approved_at_utc"),
                rs.getObject("confirmed_collection_before_transfer",Boolean.class),rs.getTimestamp("created_at").toLocalDateTime(),rs.getTimestamp("updated_at").toLocalDateTime(),List.of());
        return new Row(view,rs.getString("original_provider_currency"),rs.getBigDecimal("original_provider_amount"),
                rs.getBigDecimal("original_exchange_rate"),uuid(rs,"collection_evidence_id"));
    }

    private static UUID uuid(ResultSet rs, String col) throws SQLException {
        String value=rs.getString(col);
        return value == null ? null : UUID.fromString(value);
    }
    private static State state(ResultSet rs, String col) throws SQLException {
        String value=rs.getString(col);
        return value == null ? null : State.valueOf(value);
    }
    private static String str(UUID id) { return id == null ? null : id.toString(); }

    private Case decode(String value) {
        try { return json.readValue(value, Case.class); }
        catch (JsonProcessingException ex) { throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR, ex); }
    }
    private String encode(Case value) {
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException ex) { throw new AppException(ErrorCode.INTERNAL_SERVER_ERROR, ex); }
    }
}
