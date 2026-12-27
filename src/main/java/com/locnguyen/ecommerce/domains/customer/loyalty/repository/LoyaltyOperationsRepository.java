package com.locnguyen.ecommerce.domains.customer.loyalty.repository;

import static com.locnguyen.ecommerce.domains.customer.loyalty.repository.LoyaltyCatalogRepository.instant;
import static com.locnguyen.ecommerce.domains.customer.loyalty.repository.LoyaltyCatalogRepository.utc;

import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyDtos.Status;
import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyOperationsModels.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class LoyaltyOperationsRepository {
    private final JdbcClient jdbc;

    private static final String CURRENT = """
            SELECT r.id,r.status,m.revision,m.cycle_id,m.assignee_id,m.assignment_known,m.preparation
            FROM loyalty_redemptions r LEFT JOIN loyalty_redemption_operations m ON m.redemption_id=r.id
            """;

    public List<Current> current(Collection<UUID> ids) {
        return jdbc.sql(CURRENT + " WHERE r.id IN (:ids)")
                .param("ids", ids.stream().map(UUID::toString).toList()).query(LoyaltyOperationsRepository::row).list();
    }

    public Optional<Current> current(UUID id) {
        return jdbc.sql(CURRENT + " WHERE r.id=:id").param("id", id.toString())
                .query(LoyaltyOperationsRepository::row).optional();
    }

    /** Caller holds the canonical account + redemption lock (same order as business writer). */
    public Current lockedMetadata(UUID id, Status status) {
        return jdbc.sql("""
                SELECT redemption_id AS id,:status AS status,revision,cycle_id,assignee_id,assignment_known,preparation
                FROM loyalty_redemption_operations WHERE redemption_id=:id FOR UPDATE
                """).param("id", id.toString()).param("status", status.name())
                .query(LoyaltyOperationsRepository::row).optional()
                .orElse(new Current(id,status,0,Metadata.unknown()));
    }

    public void ensureUnknownShell(UUID id) {
        jdbc.sql("""
                INSERT INTO loyalty_redemption_operations(redemption_id,revision,assignment_known)
                VALUES (:id,0,FALSE)
                ON DUPLICATE KEY UPDATE redemption_id=loyalty_redemption_operations.redemption_id
                """).param("id",id.toString()).update();
    }

    public int change(Current current, Metadata next) {
        return jdbc.sql("""
                UPDATE loyalty_redemption_operations
                SET revision=revision+1,cycle_id=:cycle,assignee_id=:assignee,assignment_known=:known,preparation=:prep
                WHERE redemption_id=:id AND revision=:revision
                """).param("id",current.id().toString()).param("revision",current.revision())
                .param("cycle",str(next.cycleId())).param("assignee",str(next.assigneeId()))
                .param("known",next.assignmentKnown()).param("prep",name(next.preparation())).update();
    }

    public void audit(UUID id, long revision, String action, UUID actor, Instant now, String reason,
            Metadata before, Metadata after) {
        jdbc.sql("""
                INSERT INTO loyalty_operations_history(redemption_id,revision,action,actor_id,occurred_at,reason,
                    before_cycle_id,before_assignee_id,before_assignment_known,before_preparation,
                    after_cycle_id,after_assignee_id,after_assignment_known,after_preparation)
                VALUES(:id,:revision,:action,:actor,:now,:reason,:beforeCycle,:beforeAssignee,:beforeKnown,:beforePrep,
                    :afterCycle,:afterAssignee,:afterKnown,:afterPrep)
                """).param("id",id.toString()).param("revision",revision).param("action",action)
                .param("actor",actor.toString()).param("now",utc(now)).param("reason",reason)
                .param("beforeCycle",str(before.cycleId())).param("beforeAssignee",str(before.assigneeId()))
                .param("beforeKnown",before.assignmentKnown()).param("beforePrep",name(before.preparation()))
                .param("afterCycle",str(after.cycleId())).param("afterAssignee",str(after.assigneeId()))
                .param("afterKnown",after.assignmentKnown()).param("afterPrep",name(after.preparation())).update();
    }

    public Page<Change> history(UUID id, Pageable page) {
        var list=jdbc.sql("""
                SELECT * FROM loyalty_operations_history WHERE redemption_id=:id
                ORDER BY id DESC LIMIT :limit OFFSET :offset
                """).param("id",id.toString()).param("limit",page.getPageSize()).param("offset",page.getOffset())
                .query((rs,n)->new Change(rs.getLong("revision"),rs.getString("action"),uuid(rs,"actor_id"),
                        instant(rs,"occurred_at"),rs.getString("reason"),rs.getString("permission_scope"),metadata(rs,"before_"),metadata(rs,"after_"))).list();
        long count=jdbc.sql("SELECT COUNT(*) FROM loyalty_operations_history WHERE redemption_id=:id")
                .param("id",id.toString()).query(Long.class).single();
        return new PageImpl<>(list,page,count);
    }

    /** Existing support/warehouse actor allowlists plus actual active, exclusively operational STAFF role. */
    public List<Assignee> eligible(Set<UUID> groupedIds) {
        if(groupedIds.isEmpty()) return List.of();
        return jdbc.sql("""
                SELECT u.id,TRIM(CONCAT(COALESCE(u.first_name,''),' ',COALESCE(u.last_name,''))) display_name
                FROM users u WHERE u.id IN (:ids) AND u.is_deleted=FALSE AND u.status='ACTIVE'
                  AND EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id=ur.role_id
                              WHERE ur.user_id=u.id AND r.name='STAFF')
                  AND NOT EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id=ur.role_id
                              WHERE ur.user_id=u.id AND r.name IN ('ADMIN','SUPER_ADMIN','CUSTOMER'))
                ORDER BY display_name,u.id
                """).param("ids",groupedIds.stream().map(UUID::toString).toList()).query((rs,n)->{
                    UUID id=uuid(rs,"id");
                    String display=rs.getString("display_name");
                    return new Assignee(id,display==null||display.isBlank()?id.toString():display);
                }).list();
    }

    private static Current row(ResultSet rs,int n)throws SQLException {
        return new Current(uuid(rs,"id"),Status.valueOf(rs.getString("status")),rs.getLong("revision"),metadata(rs,""));
    }

    private static Metadata metadata(ResultSet rs,String prefix)throws SQLException {
        String preparation=rs.getString(prefix+"preparation");
        return new Metadata(uuid(rs,prefix+"cycle_id"),uuid(rs,prefix+"assignee_id"),
                rs.getBoolean(prefix+"assignment_known"),preparation==null?null:Preparation.valueOf(preparation));
    }

    static UUID uuid(ResultSet rs,String name)throws SQLException {
        String id=rs.getString(name);
        return id==null?null:UUID.fromString(id);
    }

    private static String str(UUID id) { return id==null?null:id.toString(); }
    private static String name(Preparation state) { return state==null?null:state.name(); }

    public record Current(UUID id,Status status,long revision,Metadata metadata) {}
}
