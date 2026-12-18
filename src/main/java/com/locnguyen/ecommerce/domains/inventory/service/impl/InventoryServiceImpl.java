package com.locnguyen.ecommerce.domains.inventory.service.impl;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.common.utils.SecurityUtils;
import com.locnguyen.ecommerce.domains.inventory.dto.*;
import com.locnguyen.ecommerce.domains.inventory.entity.Inventory;
import com.locnguyen.ecommerce.domains.inventory.entity.InventoryReservation;
import com.locnguyen.ecommerce.domains.inventory.entity.StockMovement;
import com.locnguyen.ecommerce.domains.inventory.entity.Warehouse;
import com.locnguyen.ecommerce.domains.inventory.enums.ReservationStatus;
import com.locnguyen.ecommerce.domains.inventory.enums.StockMovementType;
import com.locnguyen.ecommerce.domains.inventory.mapper.InventoryMapper;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryRepository;
import com.locnguyen.ecommerce.domains.inventory.repository.InventoryReservationRepository;
import com.locnguyen.ecommerce.domains.inventory.repository.StockMovementRepository;
import com.locnguyen.ecommerce.domains.inventory.service.InventoryService;
import com.locnguyen.ecommerce.domains.inventory.service.WarehouseService;
import com.locnguyen.ecommerce.domains.inventory.specification.InventorySpecification;
import com.locnguyen.ecommerce.domains.productvariant.entity.ProductVariant;
import com.locnguyen.ecommerce.domains.productvariant.repository.ProductVariantRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class InventoryServiceImpl implements InventoryService {

    private final InventoryRepository inventoryRepository;
    private final InventoryReservationRepository reservationRepository;
    private final StockMovementRepository stockMovementRepository;
    private final WarehouseService warehouseService;
    private final ProductVariantRepository productVariantRepository;
    private final InventoryMapper inventoryMapper;

    // ─── Read operations ─────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public PagedResponse<InventoryListItemResponse> getInventories(InventoryFilter filter, Pageable pageable) {
        var filterSpec = InventorySpecification.withFilter(filter);
        if (pageable.getSort().getOrderFor("available") != null) {
            filterSpec = filterSpec.and(InventorySpecification.withAvailableSort(pageable.getSort()));
            // A sorted Pageable would override the expression in the Criteria query.
            pageable = pageable.isPaged() ? PageRequest.of(pageable.getPageNumber(), pageable.getPageSize()) : Pageable.unpaged();
        }
        Page<Inventory> page = inventoryRepository.findAll(filterSpec, pageable);
        return PagedResponse.of(page.map(inventoryMapper::toListItemResponse));
    }

    @Override
    @Transactional(readOnly = true)
    public Page<OrderHoldListItem> findOrderHolds(
            String orderCode, UUID warehouseId, UUID variantId, ReservationStatus status, Pageable pageable) {
        return reservationRepository.findOrderHolds(orderCode, warehouseId, variantId, status, pageable);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<OrderHoldListItem> findScopedOrderHolds(
            String orderCode, Set<UUID> warehouseIds, UUID variantId, ReservationStatus status, Pageable pageable) {
        if (warehouseIds.isEmpty()) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        return reservationRepository.findScopedOrderHolds(orderCode, warehouseIds, variantId, status, pageable);
    }

    @Transactional(readOnly = true)
    public List<InventoryResponse> getInventoryByVariant(UUID variantId) {
        validateVariant(variantId);
        List<Inventory> inventories = inventoryRepository.findByVariantId(variantId);
        return inventories.stream()
                .filter(inventory -> !inventory.getWarehouse().isDeleted())
                .map(inventoryMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<InventoryResponse> getInventoryByWarehouse(UUID warehouseId) {
        warehouseService.findOrThrow(warehouseId);
        List<Inventory> inventories = inventoryRepository.findByWarehouseId(warehouseId);
        return inventories.stream()
                .filter(inventory -> !inventory.getVariant().isDeleted())
                .filter(inventory -> inventory.getVariant().getProduct() == null
                        || !inventory.getVariant().getProduct().isDeleted())
                .map(inventoryMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public InventoryResponse getInventoryDetail(UUID variantId, UUID warehouseId) {
        validateVariant(variantId);
        warehouseService.findOrThrow(warehouseId);
        Inventory inventory = inventoryRepository.findByVariantIdAndWarehouseId(variantId, warehouseId)
                .orElseThrow(() -> new AppException(ErrorCode.INVENTORY_NOT_FOUND));
        return inventoryMapper.toResponse(inventory);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StockCandidate> findStockCandidates(List<UUID> variantIds) {
        return inventoryRepository.findStockCandidates(variantIds);
    }

    @Transactional(readOnly = true)
    public PagedResponse<StockMovementResponse> getStockMovements(StockFilter filter, Pageable pageable) {
        Page<StockMovement> page = stockMovementRepository.filter(
                filter.getVariantId(), filter.getWarehouseId(), filter.getMovementType(), pageable);
        List<StockMovementResponse> items = page.getContent().stream()
                .map(inventoryMapper::toResponse).toList();
        return PagedResponse.of(items, page);
    }

    // ─── Stock adjustment operations ─────────────────────────────────────────

    /**
     * Import stock — increases on_hand. Creates inventory record if not exists.
     */
    @Transactional
    public StockMovementResponse importStock(UUID variantId, UUID warehouseId, int quantity, String note) {
        validateVariant(variantId);
        Warehouse warehouse = warehouseService.findOrThrow(warehouseId);

        Inventory inventory = getOrCreateInventory(variantId, warehouse);
        return changeOnHand(inventory, StockMovementType.IMPORT, quantity, note, null, null);
    }

    /**
     * Export stock — decreases on_hand. Cannot go below reserved count.
     */
    @Transactional
    public StockMovementResponse exportStock(UUID variantId, UUID warehouseId, int quantity, String note) {
        validateVariant(variantId);
        warehouseService.findOrThrow(warehouseId);

        Inventory inventory = lockInventory(variantId, warehouseId);
        return changeOnHand(inventory, StockMovementType.EXPORT, quantity, note, null, null);
    }

    /**
     * Adjust stock — manual inventory adjustment. Positive quantity increases, negative decreases.
     */
    @Transactional
    public StockMovementResponse adjustStock(AdjustStockRequest request) {
        StockMovementType type = request.getMovementType();
        int quantity = request.getQuantity();
        if (quantity == 0 || (type != StockMovementType.ADJUST && quantity < 0)) {
            throw new AppException(ErrorCode.VALIDATION_ERROR,
                    "ADJUST requires a nonzero quantity; IMPORT, EXPORT and RETURN require a positive quantity");
        }
        if (type == StockMovementType.RESERVE || type == StockMovementType.RELEASE) {
            throw new AppException(ErrorCode.VALIDATION_ERROR,
                    "Adjustment movement type must be ADJUST, IMPORT, EXPORT or RETURN");
        }

        validateVariant(request.getVariantId());
        warehouseService.findOrThrow(request.getWarehouseId());
        Inventory inventory = lockInventory(request.getVariantId(), request.getWarehouseId());
        if (request.getExpectedVersion() != null && !request.getExpectedVersion().equals(inventory.getVersion())) {
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        }
        return changeOnHand(inventory, type, quantity, request.getNote(), null, null);
    }

    /**
     * Return stock — increases on_hand (e.g., customer returns goods).
     */
    @Transactional
    public StockMovementResponse returnStock(UUID variantId, UUID warehouseId, int quantity,
                                             String referenceType, String referenceId) {
        validateVariant(variantId);
        warehouseService.findOrThrow(warehouseId);

        Inventory inventory = lockInventory(variantId, warehouseId);
        return changeOnHand(inventory, StockMovementType.RETURN, quantity,
                "Returned stock", referenceType, referenceId);
    }

    // ─── Reservation operations ──────────────────────────────────────────────

    @Override
    @Transactional
    public Optional<LocalDateTime> tryReserveExchangeStock(UUID variantId, UUID warehouseId, int quantity, UUID exchangeId) {
        validateVariant(variantId);
        warehouseService.findOrThrow(warehouseId);
        var inventory = inventoryRepository.findByVariantIdAndWarehouseIdWithLock(variantId, warehouseId);
        if (inventory.isEmpty() || inventory.get().getAvailable() < quantity) {
            return Optional.empty();
        }
        ReserveStockRequest request = new ReserveStockRequest();
        request.setVariantId(variantId);
        request.setWarehouseId(warehouseId);
        request.setQuantity(quantity);
        request.setReferenceType("EXCHANGE");
        request.setReferenceId(exchangeId.toString());
        request.setExpiresAt(LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS).plusHours(48));
        return Optional.of(reserveStock(request).getExpiresAt());
    }

    @Override
    @Transactional
    public Optional<ProductVariant> transferExchangeStock(UUID exchangeId, UUID variantId, int quantity, String orderCode) {
        var hold = reservationRepository.findByReferenceTypeAndReferenceIdAndVariantIdAndStatus(
                "EXCHANGE", exchangeId.toString(), variantId, ReservationStatus.PENDING);
        if (hold.isEmpty()) {
            return Optional.empty();
        }
        InventoryReservation reservation = hold.get();
        if (reservation.getExpiresAt() == null || !reservation.getExpiresAt().isAfter(LocalDateTime.now(ZoneOffset.UTC))
                || reservation.getQuantity() != quantity || reservation.getVariant().isDeleted()) {
            return Optional.empty();
        }
        reservation.setReferenceType("ORDER");
        reservation.setReferenceId(orderCode);
        reservation.setExpiresAt(null);
        return Optional.of(reservation.getVariant());
    }

    /**
     * Reserve stock for an order. Increases reserved. Atomic check prevents oversell.
     */
    @Transactional
    public InventoryReservation reserveStock(ReserveStockRequest request) {
        validateVariant(request.getVariantId());
        Warehouse warehouse = warehouseService.findOrThrow(request.getWarehouseId());

        Inventory inventory = lockInventory(request.getVariantId(), request.getWarehouseId());
        int quantity = request.getQuantity();
        int available = inventory.getAvailable();
        if (available < quantity) {
            throw new AppException(ErrorCode.INVENTORY_NOT_ENOUGH,
                    "Available stock is " + available + ", requested " + quantity);
        }

        StockBalance before = StockBalance.of(inventory);
        inventory.setReserved(before.reserved() + quantity);
        recordMovement(inventory, StockMovementType.RESERVE, quantity, before,
                "Reserved for " + request.getReferenceType() + ":" + request.getReferenceId(),
                request.getReferenceType(), request.getReferenceId());

        InventoryReservation reservation = new InventoryReservation();
        reservation.setVariant(inventory.getVariant());
        reservation.setWarehouse(warehouse);
        reservation.setReferenceType(request.getReferenceType());
        reservation.setReferenceId(request.getReferenceId());
        reservation.setQuantity(request.getQuantity());
        reservation.setExpiresAt(request.getExpiresAt());
        reservation = reservationRepository.save(reservation);

        log.info("Stock reserved: variantId={} warehouseId={} qty={} ref={}:{} by={}",
                request.getVariantId(), request.getWarehouseId(), request.getQuantity(),
                request.getReferenceType(), request.getReferenceId(), SecurityUtils.getCurrentUsernameOrSystem());
        return reservation;
    }

    /**
     * Release reserved stock (on order cancel). Decreases reserved.
     */
    @Transactional
    public void releaseStock(String referenceType, String referenceId) {
        List<InventoryReservation> reservations = reservationRepository
                .findByReferenceTypeAndReferenceIdAndStatus(referenceType, referenceId, ReservationStatus.PENDING);

        if (reservations.isEmpty()) {
            return;
        }

        for (InventoryReservation reservation : reservations) {
            releaseReservation(reservation, referenceType, referenceId);
        }
    }

    /**
     * Release reserved stock for a specific variant (on order cancel per line item).
     */
    @Transactional
    public void releaseStockForVariant(String referenceType, String referenceId, UUID variantId) {
        InventoryReservation reservation = reservationRepository
                .findByReferenceTypeAndReferenceIdAndVariantIdAndStatus(
                        referenceType, referenceId, variantId, ReservationStatus.PENDING)
                .orElse(null);

        if (reservation == null) {
            log.warn("No pending reservation found for ref={}:{} variantId={}",
                    referenceType, referenceId, variantId);
            return;
        }

        releaseReservation(reservation, referenceType, referenceId);
    }

    /**
     * Complete order — decrease both on_hand and reserved (physical shipment).
     */
    @Transactional
    public void completeOrder(String referenceType, String referenceId) {
        List<InventoryReservation> reservations = reservationRepository
                .findByReferenceTypeAndReferenceIdAndStatus(referenceType, referenceId, ReservationStatus.PENDING);

        if (reservations.isEmpty()) {
            throw new AppException(ErrorCode.STOCK_RESERVATION_FAILED,
                    "No pending reservations for " + referenceId);
        }

        String actor = SecurityUtils.getCurrentUsernameOrSystem();

        for (InventoryReservation reservation : reservations) {
            Inventory inventory = lockInventory(reservation.getVariant().getId(), reservation.getWarehouse().getId());
            StockBalance before = StockBalance.of(inventory);
            int quantity = reservation.getQuantity();
            if (before.reserved() < quantity || before.onHand() < before.reserved()) {
                throw new AppException(ErrorCode.STOCK_RESERVATION_FAILED,
                        "Failed to complete reservation " + reservation.getId());
            }

            inventory.setOnHand(before.onHand() - quantity);
            inventory.setReserved(before.reserved() - quantity);
            recordMovement(inventory, StockMovementType.EXPORT, quantity, before,
                    "Order completed " + referenceType + ":" + referenceId, referenceType, referenceId);

            reservation.setStatus(ReservationStatus.RELEASED);
            reservationRepository.save(reservation);
        }

        log.info("Order stock completed: ref={}:{} reservations={} by={}",
                referenceType, referenceId, reservations.size(), actor);
    }

    // ─── Auto-release expired reservations ───────────────────────────────────

    /**
     * Scheduled task to auto-release expired reservations.
     * Called by a @Scheduled method or on application startup.
     */
    @Transactional(readOnly = true)
    public List<String> findExpiredOrderReferences(LocalDateTime now) {
        return reservationRepository.findExpiredOrderReferences(now);
    }

    @Transactional(readOnly = true)
    public boolean hasCompleteOrderHold(String orderCode, Map<UUID, Integer> quantities, LocalDateTime now) {
        List<InventoryReservation> reservations = reservationRepository
                .findByReferenceTypeAndReferenceIdAndStatus("ORDER", orderCode, ReservationStatus.PENDING);
        return !quantities.isEmpty() && reservations.stream()
                .allMatch(r -> now == null || r.getExpiresAt() == null || r.getExpiresAt().isAfter(now))
                && quantities.equals(reservations.stream().collect(Collectors.groupingBy(
                        r -> r.getVariant().getId(), Collectors.summingInt(InventoryReservation::getQuantity))));
    }

    @Transactional
    public boolean makeOrderHoldDurable(String orderCode, Map<UUID, Integer> quantities, LocalDateTime now) {
        if (!hasCompleteOrderHold(orderCode, quantities, now)) return false;
        List<InventoryReservation> reservations = reservationRepository
                .findByReferenceTypeAndReferenceIdAndStatus("ORDER", orderCode, ReservationStatus.PENDING);
        reservations.forEach(r -> r.setExpiresAt(null));
        reservationRepository.saveAll(reservations);
        return true;
    }

    @Transactional(readOnly = true)
    public LocalDateTime getOrderHoldExpiry(String orderCode) {
        return reservationRepository.findByReferenceTypeAndReferenceIdAndStatus(
                "ORDER", orderCode, ReservationStatus.PENDING).stream()
                .map(InventoryReservation::getExpiresAt)
                .filter(java.util.Objects::nonNull)
                .min(LocalDateTime::compareTo).orElse(null);
    }

    @Transactional
    public int releaseExpiredReservations() {
        List<InventoryReservation> expired = java.util.stream.Stream.concat(
                reservationRepository.findExpiredReservations(LocalDateTime.now()).stream()
                        .filter(reservation -> !"ORDER".equals(reservation.getReferenceType())
                                && !"EXCHANGE".equals(reservation.getReferenceType())),
                reservationRepository.findExpiredExchangeReservations(LocalDateTime.now(ZoneOffset.UTC)).stream())
                .toList();

        if (expired.isEmpty()) {
            return 0;
        }

        String actor = SecurityUtils.getCurrentUsernameOrSystem();
        int released = 0;

        for (InventoryReservation reservation : expired) {
            try {
                releaseStockForVariant(
                        reservation.getReferenceType(),
                        reservation.getReferenceId(),
                        reservation.getVariant().getId()
                );
                released++;
            } catch (Exception e) {
                log.error("Failed to auto-release expired reservation: id={}", reservation.getId(), e);
            }
        }

        if (released > 0) {
            log.info("Auto-released {} expired reservations by={}", released, actor);
        }
        return released;
    }

    // ─── Internal helpers ────────────────────────────────────────────────────

    private void validateVariant(UUID variantId) {
        if (!productVariantRepository.existsByIdAndDeletedFalse(variantId)) {
            throw new AppException(ErrorCode.PRODUCT_VARIANT_NOT_FOUND);
        }
    }

    private Inventory getOrCreateInventory(UUID variantId, Warehouse warehouse) {
        return inventoryRepository.findByVariantIdAndWarehouseIdWithLock(variantId, warehouse.getId())
                .orElseGet(() -> {
                    ProductVariant variant = productVariantRepository.findByIdAndDeletedFalse(variantId)
                            .orElseThrow(() -> new AppException(ErrorCode.PRODUCT_VARIANT_NOT_FOUND));

                    Inventory newInv = new Inventory();
                    newInv.setVariant(variant);
                    newInv.setWarehouse(warehouse);
                    return inventoryRepository.save(newInv);
                });
    }

    private void releaseReservation(InventoryReservation reservation, String referenceType, String referenceId) {
        UUID variantId = reservation.getVariant().getId();
        Inventory inventory = lockInventory(variantId, reservation.getWarehouse().getId());
        StockBalance before = StockBalance.of(inventory);
        int quantity = reservation.getQuantity();
        if (before.reserved() < quantity) {
            throw new AppException(ErrorCode.STOCK_RESERVATION_FAILED,
                    "Failed to release reservation " + reservation.getId());
        }

        inventory.setReserved(before.reserved() - quantity);
        recordMovement(inventory, StockMovementType.RELEASE, quantity, before,
                "Released from " + referenceType + ":" + referenceId, referenceType, referenceId);
        reservation.setStatus(ReservationStatus.RELEASED);
        reservationRepository.save(reservation);

        log.info("Stock released: variantId={} qty={} ref={}:{} by={}",
                variantId, quantity, referenceType, referenceId, SecurityUtils.getCurrentUsernameOrSystem());
    }

    private Inventory lockInventory(UUID variantId, UUID warehouseId) {
        return inventoryRepository.findByVariantIdAndWarehouseIdWithLock(variantId, warehouseId)
                .orElseThrow(() -> new AppException(ErrorCode.INVENTORY_NOT_FOUND));
    }

    private StockMovementResponse changeOnHand(Inventory inventory, StockMovementType type, int quantity,
                                              String note, String referenceType, String referenceId) {
        StockBalance before = StockBalance.of(inventory);
        long delta = type == StockMovementType.EXPORT ? -(long) quantity : quantity;
        long afterOnHand = before.onHand() + delta;
        if (afterOnHand < before.reserved()) {
            throw new AppException(ErrorCode.INVENTORY_NOT_ENOUGH,
                    "Cannot adjust: would leave on_hand below reserved count");
        }
        if (afterOnHand > Integer.MAX_VALUE) {
            throw new AppException(ErrorCode.VALIDATION_ERROR, "Resulting on_hand exceeds the supported maximum");
        }

        inventory.setOnHand((int) afterOnHand);
        StockMovement movement = recordMovement(inventory, type, quantity, before, note, referenceType, referenceId);
        log.info("Stock changed: variantId={} warehouseId={} type={} qty={} by={}",
                inventory.getVariant().getId(), inventory.getWarehouse().getId(), type, quantity,
                SecurityUtils.getCurrentUsernameOrSystem());
        return inventoryMapper.toResponse(movement);
    }

    private StockMovement recordMovement(Inventory inventory, StockMovementType type, int quantity,
                                         StockBalance before, String note, String referenceType, String referenceId) {
        // Flush each stock change so the version advances even when a later change offsets it.
        inventoryRepository.flush();

        StockMovement movement = StockMovement.capture(inventory, type, quantity, before.onHand(),
                before.reserved(), note, referenceType, referenceId);
        return stockMovementRepository.save(movement);
    }

    private record StockBalance(int onHand, int reserved) {
        private static StockBalance of(Inventory inventory) {
            return new StockBalance(inventory.getOnHand(), inventory.getReserved());
        }
    }
}
