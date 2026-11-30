package com.locnguyen.ecommerce.domains.idempotency.service.impl;

import com.locnguyen.ecommerce.domains.idempotency.entity.IdempotencyKey;
import com.locnguyen.ecommerce.domains.idempotency.repository.IdempotencyKeyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class IdempotencyClaimWriter {
    private final IdempotencyKeyRepository repository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public IdempotencyKey recover(java.util.function.Supplier<IdempotencyKey> evaluateLockedClaim) {
        return evaluateLockedClaim.get();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public IdempotencyKey insert(IdempotencyKey record) {
        return repository.saveAndFlush(record);
    }
}
