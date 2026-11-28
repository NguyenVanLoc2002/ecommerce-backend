package com.locnguyen.ecommerce.domains.shippingpolicy;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class FreeShippingPolicyService {
    private final JdbcClient jdbc;

    public record Policy(boolean enabled, BigDecimal threshold, int revision) {}

    public record Change(@NotNull Boolean enabled, @Positive @Digits(integer = 18, fraction = 0) BigDecimal threshold,
                         @NotNull @Min(0) Integer revision) {}

    public record Progress(boolean enabled, BigDecimal threshold, BigDecimal eligibleAmount,
                           BigDecimal remainingAmount, boolean qualified, String currency, int policyRevision) {}

    @Transactional(readOnly = true)
    public Policy get() {
        return jdbc.sql("SELECT enabled, threshold, revision FROM shop_free_shipping_policy WHERE id = 1")
                .query((row, index) -> new Policy(row.getBoolean("enabled"), row.getBigDecimal("threshold"),
                        row.getInt("revision")))
                .single();
    }

    @Transactional
    public Policy update(Change change) {
        if (change.enabled() && change.threshold() == null) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "A threshold is required when enabling free shipping");
        }
        int updated = jdbc.sql("""
                UPDATE shop_free_shipping_policy
                SET enabled = :enabled, threshold = :threshold, revision = revision + 1,
                    updated_by = :actor, updated_at = CURRENT_TIMESTAMP(6)
                WHERE id = 1 AND revision = :revision
                """).param("enabled", change.enabled()).param("threshold", change.threshold(), java.sql.Types.DECIMAL)
                .param("actor", SecurityUtils.getCurrentUsernameOrSystem()).param("revision", change.revision()).update();
        if (updated == 0) {
            throw new AppException(ErrorCode.CONFLICT, "Free shipping policy changed. Reload before saving.");
        }
        return get();
    }

    public Progress evaluate(BigDecimal eligibleAmount) {
        Policy policy = get();
        if (!policy.enabled()) {
            return null;
        }
        BigDecimal remaining = policy.threshold().subtract(eligibleAmount).max(BigDecimal.ZERO);
        return new Progress(true, policy.threshold(), eligibleAmount, remaining, remaining.signum() == 0,
                "VND", policy.revision());
    }
}
