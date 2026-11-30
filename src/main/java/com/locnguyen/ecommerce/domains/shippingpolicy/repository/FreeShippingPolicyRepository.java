package com.locnguyen.ecommerce.domains.shippingpolicy.repository;

import com.locnguyen.ecommerce.domains.shippingpolicy.model.FreeShippingModels.Change;
import com.locnguyen.ecommerce.domains.shippingpolicy.model.FreeShippingModels.Policy;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class FreeShippingPolicyRepository {
    private final JdbcClient jdbc;

    public Policy get() {
        return jdbc.sql("SELECT enabled, threshold, revision FROM shop_free_shipping_policy WHERE id = 1")
                .query((row, index) -> new Policy(row.getBoolean("enabled"), row.getBigDecimal("threshold"),
                        row.getInt("revision")))
                .single();
    }

    public int update(Change change, String actor) {
        return jdbc.sql("""
                UPDATE shop_free_shipping_policy
                SET enabled = :enabled, threshold = :threshold, revision = revision + 1,
                    updated_by = :actor, updated_at = CURRENT_TIMESTAMP(6)
                WHERE id = 1 AND revision = :revision
                """).param("enabled", change.enabled()).param("threshold", change.threshold(), java.sql.Types.DECIMAL)
                .param("actor", actor).param("revision", change.revision()).update();
    }
}
