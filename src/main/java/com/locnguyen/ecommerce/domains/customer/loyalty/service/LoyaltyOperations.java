package com.locnguyen.ecommerce.domains.customer.loyalty.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyDtos.Status;
import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyOperationsModels.*;
import com.locnguyen.ecommerce.domains.customer.loyalty.repository.LoyaltyOperationsRepository;
import com.locnguyen.ecommerce.domains.customer.loyalty.repository.LoyaltyOperationsRepository.Current;
import com.locnguyen.ecommerce.domains.customer.loyalty.repository.LoyaltyRedemptionRepository;
import com.locnguyen.ecommerce.domains.customer.repository.CustomerRepository;
import com.locnguyen.ecommerce.domains.customer.repository.MembershipLedgerRepository;
import com.locnguyen.ecommerce.domains.user.permission.service.EffectivePermissions;
import com.locnguyen.ecommerce.domains.user.enums.RoleName;
import com.locnguyen.ecommerce.domains.user.service.ActiveActorLookup.Actor;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class LoyaltyOperations {
    public static final String ASSIGNMENT = "loyalty.assignment.manage";
    public static final String PREPARATION = "loyalty.preparation.write";
    public static final String REPORT = "loyalty.report.read";

    private final LoyaltyAccess access;
    private final LoyaltyAccess.StaffGroups groups;
    private final EffectivePermissions permissions;
    private final LoyaltyOperationsRepository operations;
    private final LoyaltyRedemptionRepository redemptions;
    private final CustomerRepository customers;
    private final MembershipLedgerRepository accounts;
    private final LoyaltyCommands commands;

    @Transactional(readOnly=true,isolation=Isolation.READ_COMMITTED)
    public Capabilities capabilities() {
        Actor actor=requireCurrentRead();
        return capabilities(actor,eligibleIds());
    }

    @Transactional(readOnly=true,isolation=Isolation.READ_COMMITTED)
    public List<Operations> batch(List<UUID> ids) {
        if(ids==null||ids.isEmpty()||ids.size()>100||Set.copyOf(ids).size()!=ids.size())
            throw new AppException(ErrorCode.BAD_REQUEST,"Select 1 to 100 distinct redemptions");
        Actor actor=requireCurrentRead();
        Set<UUID> eligible=eligibleIds();
        Capabilities caps=capabilities(actor,eligible);
        var rows=operations.current(ids);
        if(rows.size()!=ids.size()) throw new AppException(ErrorCode.NOT_FOUND);
        return rows.stream().map(row->view(row,actor,caps,eligible)).toList();
    }

    @Transactional(readOnly=true,isolation=Isolation.READ_COMMITTED)
    public Operations get(UUID id) {
        return batch(List.of(id)).get(0);
    }

    @Transactional(readOnly=true,isolation=Isolation.READ_COMMITTED)
    public List<Assignee> assignees() {
        Actor actor=requireCurrentRead();
        if(!manager(actor)||!permissions.hasCurrentGlobalPermission(actor.id(),ASSIGNMENT)) deny();
        return operations.eligible(groupedIds());
    }

    @Transactional(readOnly=true,isolation=Isolation.READ_COMMITTED)
    public PagedResponse<Change> history(UUID id,Pageable page) {
        requireCurrentRead();
        operations.current(id).orElseThrow(()->new AppException(ErrorCode.NOT_FOUND));
        return PagedResponse.of(operations.history(id,page));
    }

    public Operations assign(UUID id, AssignmentInput input, String key) {
        return command(id,true,input.revision(),input.assigneeId(),null,input.reason(),input,key);
    }

    public Operations prepare(UUID id, PreparationInput input, String key) {
        return command(id,false,input.revision(),null,input.preparation(),input.reason(),input,key);
    }

    private Operations command(UUID id,boolean assignment,long revision,UUID target,Preparation preparation,
            String reason,Object payload,String key) {
        UUID initiatingActor=requireCurrentRead().id();
        AtomicReference<Authorized> context=new AtomicReference<>();
        return commands.runAuthorized(initiatingActor,assignment?"LOY_OP_ASSIGN":"LOY_OP_PREP",key,
                List.of(id,payload),Operations.class,()->{
                    // Serialize privilege changes under the existing staff control-plane lock;
                    // retain existing command -> account -> redemption lock order.
                    permissions.lockStaffWrites();
                    Actor actor=requireCurrentRead();
                    if(!initiatingActor.equals(actor.id())) deny();
                    Set<UUID> eligible=eligibleIds();
                    Capabilities caps=capabilities(actor,eligible);
                    if(assignment?!caps.assignmentManage():!caps.preparationWrite()) deny();
                    Current row=lock(id);
                    if(!assignment&&!manager(actor)&&!actor.id().equals(row.metadata().assigneeId())) deny();
                    context.set(new Authorized(row,actor,caps,eligible));
                },()->{
                    Authorized a=context.get();
                    Current row=a.row();
                    if(row.revision()!=revision) throw LoyaltyCommands.reject(ErrorCode.CONCURRENT_MODIFICATION);
                    if(!editable(row.status())) throw LoyaltyCommands.reject(ErrorCode.LOYALTY_INVALID_TRANSITION);
                    Metadata before=row.metadata();
                    Metadata after;
                    String action;
                    if(assignment) {
                        if(target!=null&&(!a.eligible().contains(target)||target.equals(a.actor().id())))
                            throw LoyaltyCommands.reject(ErrorCode.VALIDATION_ERROR,"Assignee must be an active eligible support or warehouse STAFF account");
                        after=new Metadata(before.cycleId(),target,true,before.preparation());
                        action=target==null?"UNASSIGN":before.assigneeId()==null?"ASSIGN":"REASSIGN";
                    } else {
                        var from=before.preparation();
                        if(from==null) throw LoyaltyCommands.reject(ErrorCode.LOYALTY_INVALID_TRANSITION,
                                "Legacy preparation is UNKNOWN until a legitimate replacement cycle");
                        if(from==preparation) return view(row,a.actor(),a.caps(),a.eligible());
                        boolean allowed=(from==Preparation.NOT_STARTED&&preparation==Preparation.PREPARING)
                                ||(from==Preparation.PREPARING&&preparation==Preparation.READY)
                                ||(from==Preparation.READY&&preparation==Preparation.PREPARING&&manager(a.actor()));
                        if(from==Preparation.READY&&preparation==Preparation.PREPARING&&!manager(a.actor())) deny();
                        if(!allowed) throw LoyaltyCommands.reject(ErrorCode.LOYALTY_INVALID_TRANSITION);
                        action=from==Preparation.READY?"REOPEN":preparation==Preparation.READY?"READY":"PREPARE";
                        after=new Metadata(before.cycleId(),before.assigneeId(),before.assignmentKnown(),preparation);
                    }
                    if(before.equals(after)) return view(row,a.actor(),a.caps(),a.eligible());
                    operations.ensureUnknownShell(id);
                    if(operations.change(row,after)!=1) throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
                    operations.audit(id,revision+1,action,a.actor().id(),Instant.now().truncatedTo(ChronoUnit.MICROS),
                            reason,before,after);
                    return view(new Current(id,row.status(),revision+1,after),a.actor(),a.caps(),a.eligible());
                });
    }

    private Current lock(UUID id) {
        var reference=redemptions.find(id,false).orElseThrow(()->new AppException(ErrorCode.NOT_FOUND));
        var customer=customers.findByIdAndDeletedFalse(reference.customerId())
                .orElseThrow(()->new AppException(ErrorCode.CUSTOMER_NOT_FOUND));
        accounts.lock(customer);
        if(customer.isDeleted()) throw new AppException(ErrorCode.CUSTOMER_NOT_FOUND);
        var row=redemptions.find(id,true).orElseThrow(()->new AppException(ErrorCode.NOT_FOUND));
        return operations.lockedMetadata(id,row.status());
    }

    private Operations view(Current row,Actor actor,Capabilities caps,Set<UUID> eligible) {
        Metadata m=row.metadata();
        boolean eligibleAssignee=m.assigneeId()!=null&&eligible.contains(m.assigneeId());
        EnumSet<OperationAction> allowed=EnumSet.noneOf(OperationAction.class);
        if(editable(row.status())) {
            if(caps.assignmentManage()) {
                allowed.add(OperationAction.ASSIGN);
                if(!m.assignmentKnown()||m.assigneeId()!=null) allowed.add(OperationAction.UNASSIGN);
            }
            if(caps.preparationWrite()&&(manager(actor)||(eligibleAssignee&&actor.id().equals(m.assigneeId())))) {
                if(m.preparation()==Preparation.NOT_STARTED) allowed.add(OperationAction.PREPARE);
                if(m.preparation()==Preparation.PREPARING) allowed.add(OperationAction.READY);
                if(m.preparation()==Preparation.READY&&manager(actor)) allowed.add(OperationAction.REOPEN);
            }
        }
        return new Operations(row.id(),row.revision(),m.cycleId(),m.assigneeId(),m.assignmentKnown(),
                eligibleAssignee,m.preparation(),allowed);
    }

    private Capabilities capabilities(Actor actor,Set<UUID> eligible) {
        boolean manager=manager(actor);
        return new Capabilities(manager&&permissions.hasCurrentGlobalPermission(actor.id(),ASSIGNMENT),
                (manager||eligible.contains(actor.id()))&&permissions.hasCurrentGlobalPermission(actor.id(),PREPARATION),
                manager&&permissions.hasCurrentGlobalPermission(actor.id(),REPORT));
    }

    public UUID requireReport() {
        Actor actor=requireCurrentRead();
        if(!manager(actor)||!permissions.hasCurrentGlobalPermission(actor.id(),REPORT)) deny();
        return actor.id();
    }

    private Set<UUID> groupedIds() {
        Set<UUID> ids=new HashSet<>(groups.support());
        ids.addAll(groups.warehouse());
        return ids;
    }

    private Set<UUID> eligibleIds() {
        return operations.eligible(groupedIds()).stream().map(Assignee::id).collect(Collectors.toUnmodifiableSet());
    }

    // Current JDBC-policy roles must agree with the signed and base-authorized actor.
    // In particular, avoid a persistence-context role cached before a staff-write lock.
    private Actor requireCurrentRead() {
        Actor session=access.require(LoyaltyAccess.Permission.READ);
        var account=permissions.activeAccount(session.id()).orElseThrow(()->new AppException(ErrorCode.FORBIDDEN));
        Set<String> actual=account.roles().stream().map(RoleName::name)
                .filter(session.roles()::contains).collect(Collectors.toUnmodifiableSet());
        Actor current=new Actor(session.id(),actual);
        if(!manager(current)&&(!actual.contains("STAFF")||!groupedIds().contains(current.id()))) deny();
        return current;
    }

    private static boolean manager(Actor actor) {
        return actor.roles().contains("ADMIN")||actor.roles().contains("SUPER_ADMIN");
    }

    private static boolean editable(Status status) {
        return status==Status.ACCEPTED||status==Status.REPLACEMENT_PENDING;
    }

    private static void deny() {
        throw new AppException(ErrorCode.FORBIDDEN);
    }

    record Authorized(Current row,Actor actor,Capabilities caps,Set<UUID> eligible) {}
}
