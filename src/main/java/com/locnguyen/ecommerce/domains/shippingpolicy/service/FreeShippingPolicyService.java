package com.locnguyen.ecommerce.domains.shippingpolicy.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.shippingpolicy.model.FreeShippingModels.*;
import com.locnguyen.ecommerce.domains.shippingpolicy.repository.FreeShippingPolicyRepository;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class FreeShippingPolicyService {
    private final FreeShippingPolicyRepository repository;

    @Transactional(readOnly = true)
    public Policy get() {
        return repository.get();
    }

    @Transactional
    public Policy update(Change change) {
        if (change.enabled() && change.threshold() == null) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "A threshold is required when enabling free shipping");
        }
        int updated = repository.update(change, SecurityUtils.getCurrentUsernameOrSystem());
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
