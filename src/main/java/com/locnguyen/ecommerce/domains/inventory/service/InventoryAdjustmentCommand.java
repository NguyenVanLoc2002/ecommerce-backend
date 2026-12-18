package com.locnguyen.ecommerce.domains.inventory.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.utils.RequestHashUtils;
import com.locnguyen.ecommerce.domains.idempotency.enums.IdempotencyActionType;
import com.locnguyen.ecommerce.domains.idempotency.service.IdempotencyService;
import com.locnguyen.ecommerce.domains.inventory.dto.AdjustStockRequest;
import com.locnguyen.ecommerce.domains.inventory.dto.StockMovementResponse;
import com.locnguyen.ecommerce.domains.inventory.mapper.InventoryMapper;
import com.locnguyen.ecommerce.domains.inventory.repository.StockMovementRepository;
import com.locnguyen.ecommerce.domains.user.permission.service.EffectivePermissions;
import com.locnguyen.ecommerce.domains.user.service.UserService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

@Service
public class InventoryAdjustmentCommand {
    private static final String WRITE_PERMISSION = "inventory.write";
    private final InventoryService inventory;
    private final IdempotencyService idempotency;
    private final UserService users;
    private final EffectivePermissions permissions;
    private final TransactionTemplate transactions;
    private final StockMovementRepository movements;
    private final InventoryMapper mapper;

    public InventoryAdjustmentCommand(InventoryService inventory, IdempotencyService idempotency,
            UserService users, EffectivePermissions permissions, PlatformTransactionManager transactionManager,
            StockMovementRepository movements, InventoryMapper mapper) {
        this.inventory = inventory;
        this.idempotency = idempotency;
        this.users = users;
        this.permissions = permissions;
        this.movements = movements;
        this.mapper = mapper;
        this.transactions = new TransactionTemplate(transactionManager);
        // Read current authorization and lock the latest stock row, rather than carrying
        // an earlier permission-read snapshot into the later inventory row lock.
        this.transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public StockMovementResponse execute(AdjustStockRequest request, String rawKey) {
        if (rawKey == null) {
            return inventory.adjustStock(request);
        }

        UUID actor = users.getCurrentUserId();
        var claim = idempotency.claim(actor, IdempotencyActionType.STOCK_ADJUSTMENT,
                idempotency.validateKey(rawKey), RequestHashUtils.hash(request, actor));
        if (claim.replay()) {
            return transactions.execute(status -> {
                requireCurrentWritePermission(actor);
                return movements.findById(UUID.fromString(claim.resourceId()))
                        .map(mapper::toResponse)
                        .orElseThrow(() -> new AppException(ErrorCode.IDEMPOTENCY_REPLAY_NOT_AVAILABLE));
            });
        }
        try {
            return transactions.execute(status -> {
                // A reclaimed claim cannot perform a stock write. Hold the claim lock until
                // inventory, movement, and completion commit or roll back together.
                idempotency.lockStockAdjustmentClaim(claim.id());
                requireCurrentWritePermission(actor);
                StockMovementResponse movement = inventory.adjustStock(request);
                idempotency.markComplete(claim.id(), "STOCK_MOVEMENT", movement.getId().toString(), 200);
                return movement;
            });
        } catch (RuntimeException ex) {
            ErrorCode code = ex instanceof AppException appError
                    ? appError.getErrorCode() : ErrorCode.INTERNAL_SERVER_ERROR;
            try {
                idempotency.markFailed(claim.id(), code.getCode());
            } catch (RuntimeException markingFailure) {
                ex.addSuppressed(markingFailure);
            }
            throw ex;
        }
    }

    private void requireCurrentWritePermission(UUID actor) {
        if (!permissions.hasCurrentGlobalPermission(actor, WRITE_PERMISSION)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
    }
}
