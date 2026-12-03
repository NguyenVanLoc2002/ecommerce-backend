package com.locnguyen.ecommerce.domains.inventory.service;

import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.inventory.dto.AdjustStockRequest;
import com.locnguyen.ecommerce.domains.inventory.dto.InventoryFilter;
import com.locnguyen.ecommerce.domains.inventory.dto.InventoryListItemResponse;
import com.locnguyen.ecommerce.domains.inventory.dto.InventoryResponse;
import com.locnguyen.ecommerce.domains.inventory.dto.OrderHoldListItem;
import com.locnguyen.ecommerce.domains.inventory.dto.ReserveStockRequest;
import com.locnguyen.ecommerce.domains.inventory.dto.StockCandidate;
import com.locnguyen.ecommerce.domains.inventory.dto.StockFilter;
import com.locnguyen.ecommerce.domains.inventory.dto.StockMovementResponse;
import com.locnguyen.ecommerce.domains.inventory.entity.InventoryReservation;
import com.locnguyen.ecommerce.domains.productvariant.entity.ProductVariant;
import com.locnguyen.ecommerce.domains.inventory.enums.ReservationStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.time.LocalDateTime;

public interface InventoryService {

    PagedResponse<InventoryListItemResponse> getInventories(InventoryFilter filter, Pageable pageable);

    Page<OrderHoldListItem> findOrderHolds(
            String orderCode, UUID warehouseId, UUID variantId, ReservationStatus status, Pageable pageable);

    Page<OrderHoldListItem> findScopedOrderHolds(
            String orderCode, Set<UUID> warehouseIds, UUID variantId, ReservationStatus status, Pageable pageable);

    List<InventoryResponse> getInventoryByVariant(UUID variantId);

    List<InventoryResponse> getInventoryByWarehouse(UUID warehouseId);

    InventoryResponse getInventoryDetail(UUID variantId, UUID warehouseId);

    List<StockCandidate> findStockCandidates(List<UUID> variantIds);

    PagedResponse<StockMovementResponse> getStockMovements(StockFilter filter, Pageable pageable);

    StockMovementResponse importStock(UUID variantId, UUID warehouseId, int quantity, String note);

    StockMovementResponse exportStock(UUID variantId, UUID warehouseId, int quantity, String note);

    StockMovementResponse adjustStock(AdjustStockRequest request);

    StockMovementResponse returnStock(UUID variantId, UUID warehouseId, int quantity, String referenceType, String referenceId);

    Optional<LocalDateTime> tryReserveExchangeStock(UUID variantId, UUID warehouseId, int quantity, UUID exchangeId);

    Optional<ProductVariant> transferExchangeStock(UUID exchangeId, UUID variantId, int quantity, String orderCode);

    InventoryReservation reserveStock(ReserveStockRequest request);

    void releaseStock(String referenceType, String referenceId);

    void releaseStockForVariant(String referenceType, String referenceId, UUID variantId);

    void completeOrder(String referenceType, String referenceId);

    int releaseExpiredReservations();

    List<String> findExpiredOrderReferences(LocalDateTime now);

    boolean hasCompleteOrderHold(String orderCode, Map<UUID, Integer> quantities, LocalDateTime now);

    boolean makeOrderHoldDurable(String orderCode, Map<UUID, Integer> quantities, LocalDateTime now);

    LocalDateTime getOrderHoldExpiry(String orderCode);
}
