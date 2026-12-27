package com.locnguyen.ecommerce.domains.customer.loyalty.repository;

import static com.locnguyen.ecommerce.domains.customer.loyalty.repository.LoyaltyCatalogRepository.instant;
import static com.locnguyen.ecommerce.domains.customer.loyalty.repository.LoyaltyCatalogRepository.utc;
import static com.locnguyen.ecommerce.domains.customer.loyalty.repository.LoyaltyOperationsRepository.uuid;

import com.locnguyen.ecommerce.domains.customer.loyalty.dto.LoyaltyOperationsModels.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class LoyaltyReportRepository {
    private final JdbcClient jdbc;

    /** Establish the transaction's actual repeatable-read snapshot with a consistent index read. */
    public Instant asOf() {
        return jdbc.sql("""
                SELECT UTC_TIMESTAMP(6) as snapshot_at,
                       (SELECT id FROM loyalty_redemptions ORDER BY accepted_at DESC,id DESC LIMIT 1) snapshot_anchor
                """).query((rs,n)->instant(rs,"snapshot_at")).single();
    }

    public List<ReportRow> rows(Section section,ReportFilter filter,Instant from,Instant until,int limit) {
        var parameters=new HashMap<String,Object>();
        String conditions=filters(filter,parameters);
        String projection;
        String query;
        switch(section) {
            case ACCEPTED -> {
                projection="""
                        r.id AS source_id,r.id redemption_id,r.program_id,r.reward_id,r.accepted_at occurred_at,
                        'ACCEPTED' action,NULL status,NULL assignee_id,FALSE assignment_known,NULL cycle_id,NULL points_delta
                        """;
                query=" FROM loyalty_redemptions r WHERE r.accepted_at>=:fromAt AND r.accepted_at<:untilAt"+conditions+
                        " ORDER BY r.accepted_at DESC,r.id DESC";
            }
            case WORKLOAD -> {
                projection="""
                        CAST(e.id AS CHAR) source_id,r.id redemption_id,r.program_id,r.reward_id,e.occurred_at,
                        e.action,NULL status,e.operations_assignee_id assignee_id,
                        COALESCE(e.operations_assignment_known,FALSE) assignment_known,e.operations_cycle_id cycle_id,
                        NULL points_delta
                        """;
                query=" FROM loyalty_redemption_events e JOIN loyalty_redemptions r ON r.id=e.redemption_id"+
                        " WHERE e.occurred_at>=:fromAt AND e.occurred_at<:untilAt"+conditions+
                        " ORDER BY e.occurred_at DESC,e.id DESC";
            }
            case BACKLOG -> {
                projection="""
                        r.id source_id,r.id redemption_id,r.program_id,r.reward_id,NULL occurred_at,
                        NULL action,r.status,m.assignee_id,COALESCE(m.assignment_known,FALSE) assignment_known,
                        m.cycle_id,NULL points_delta
                        """;
                query=" FROM loyalty_redemptions r LEFT JOIN loyalty_redemption_operations m ON m.redemption_id=r.id"+
                        " WHERE r.status IN ('ACCEPTED','HANDOVER_PENDING','CLAIM_REQUESTED','REPLACEMENT_PENDING')"+
                        conditions+" ORDER BY r.status,r.id";
            }
            case LEDGER -> {
                projection="""
                        CAST(l.id AS CHAR) source_id,r.id redemption_id,r.program_id,r.reward_id,l.occurred_at,
                        l.source_type action,NULL status,NULL assignee_id,FALSE assignment_known,NULL cycle_id,
                        l.available_delta points_delta
                        """;
                query=" FROM customer_membership_ledger l JOIN loyalty_redemptions r ON r.id=l.redemption_id"+
                        " WHERE l.source_type IN ('REDEMPTION_DEBIT','REDEMPTION_REVERSAL')"+
                        " AND l.occurred_at>=:fromAt AND l.occurred_at<:untilAt"+conditions+
                        " ORDER BY l.occurred_at DESC,l.id DESC";
            }
            default -> throw new IllegalArgumentException("Unknown report section");
        }
        if(section!=Section.BACKLOG) {
            parameters.put("fromAt",utc(from));
            parameters.put("untilAt",utc(until));
        }
        return jdbc.sql("SELECT "+projection+query+" LIMIT :limit").params(parameters).param("limit",limit)
                .query(LoyaltyReportRepository::row).list();
    }

    private static String filters(ReportFilter f,Map<String,Object> params) {
        var sql=new StringBuilder();
        if(f.programId()!=null) {
            sql.append(" AND r.program_id=:programId");
            params.put("programId",f.programId().toString());
        }
        if(f.rewardId()!=null) {
            sql.append(" AND r.reward_id=:rewardId");
            params.put("rewardId",f.rewardId().toString());
        }
        return sql.toString();
    }

    private static ReportRow row(ResultSet rs,int n)throws SQLException {
        return new ReportRow(rs.getString("source_id"),uuid(rs,"redemption_id"),uuid(rs,"program_id"),
                uuid(rs,"reward_id"),instant(rs,"occurred_at"),rs.getString("action"),rs.getString("status"),
                uuid(rs,"assignee_id"),rs.getBoolean("assignment_known"),uuid(rs,"cycle_id"),
                rs.getObject("points_delta",Long.class));
    }
}
