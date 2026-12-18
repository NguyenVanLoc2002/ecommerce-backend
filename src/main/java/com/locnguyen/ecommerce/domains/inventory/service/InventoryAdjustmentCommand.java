package com.locnguyen.ecommerce.domains.inventory.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.utils.RequestHashUtils;
import com.locnguyen.ecommerce.domains.idempotency.enums.IdempotencyActionType;
import com.locnguyen.ecommerce.domains.idempotency.enums.IdempotencyStatus;
import com.locnguyen.ecommerce.domains.idempotency.service.IdempotencyService;
import com.locnguyen.ecommerce.domains.inventory.dto.AdjustStockRequest;
import com.locnguyen.ecommerce.domains.inventory.dto.StockMovementResponse;
import com.locnguyen.ecommerce.domains.inventory.mapper.InventoryMapper;
import com.locnguyen.ecommerce.domains.inventory.repository.StockMovementRepository;
import com.locnguyen.ecommerce.domains.user.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class InventoryAdjustmentCommand {
    private final InventoryService inventory;
    private final IdempotencyService idempotency;
    private final UserService users;
    private final TransactionTemplate transactions;
    private final StockMovementRepository movements;
    private final InventoryMapper mapper;

    public StockMovementResponse execute(AdjustStockRequest request, String rawKey) {
        if (rawKey == null) {
            return inventory.adjustStock(request);
        }

        UUID actor = users.getCurrentUserId();
        var claim = idempotency.findOrCreateProcessing(actor, IdempotencyActionType.STOCK_ADJUSTMENT,
                idempotency.validateKey(rawKey), RequestHashUtils.hash(request, actor));
        if (claim.getStatus() == IdempotencyStatus.COMPLETED) {
            return transactions.execute(status -> movements.findById(UUID.fromString(claim.getResourceId()))
                    .map(mapper::toResponse)
                    .orElseThrow(() -> new AppException(ErrorCode.IDEMPOTENCY_REPLAY_NOT_AVAILABLE)));
        }
        try {
            return transactions.execute(status -> {
                StockMovementResponse movement = inventory.adjustStock(request);
                idempotency.markComplete(claim.getId(), "STOCK_MOVEMENT", movement.getId().toString(), 200);
                return movement;
            });
        } catch (RuntimeException ex) {
            ErrorCode code = ex instanceof AppException appError
                    ? appError.getErrorCode() : ErrorCode.INTERNAL_SERVER_ERROR;
            try {
                idempotency.markFailed(claim.getId(), code.getCode());
            } catch (RuntimeException markingFailure) {
                ex.addSuppressed(markingFailure);
            }
            throw ex;
        }
    }
}
