package com.locnguyen.ecommerce.domains.order.service;

import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.response.PagedResponse;
import com.locnguyen.ecommerce.domains.inventory.dto.OrderHoldListItem;
import com.locnguyen.ecommerce.domains.inventory.enums.ReservationStatus;
import com.locnguyen.ecommerce.domains.inventory.service.InventoryService;
import com.locnguyen.ecommerce.domains.inventory.service.ReservationWarehouseAccess;
import com.locnguyen.ecommerce.domains.order.dto.AdminReservationResponse;
import com.locnguyen.ecommerce.domains.order.dto.AdminReservationResponse.Status;
import com.locnguyen.ecommerce.domains.order.repository.OrderRepository;
import com.locnguyen.ecommerce.domains.order.repository.OrderRepository.OrderReference;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AdminReservationQuery {

    private final InventoryService inventory;
    private final OrderRepository orders;
    private final ReservationWarehouseAccess access;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PagedResponse<AdminReservationResponse> find(
            UUID orderId, UUID warehouseId, UUID variantId, Status status, Pageable pageable) {
        var warehouseAccess = access.current(warehouseId);
        Pageable stablePage = stablePage(pageable);
        String orderCode = orderId == null ? null : orders.findOrderCodeById(orderId).orElse(null);
        if (orderId != null && orderCode == null) {
            return PagedResponse.of(Page.empty(stablePage));
        }

        ReservationStatus storedStatus = status == null ? null
                : status == Status.ACTIVE ? ReservationStatus.PENDING : ReservationStatus.valueOf(status.name());
        Page<OrderHoldListItem> holds = warehouseAccess.global()
                ? inventory.findOrderHolds(orderCode, warehouseId, variantId, storedStatus, stablePage)
                : inventory.findScopedOrderHolds(orderCode, warehouseAccess.warehouseIds(), variantId, storedStatus, stablePage);
        Set<String> codes = holds.stream().map(OrderHoldListItem::orderCode)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<String, UUID> orderIds = codes.isEmpty() ? Map.of() : orders.findAllByOrderCodeIn(codes).stream()
                .collect(Collectors.toMap(order -> order.getOrderCode().toUpperCase(Locale.ROOT), OrderReference::getId));

        return PagedResponse.of(holds.map(hold -> new AdminReservationResponse(
                hold.id(),
                hold.orderCode() == null ? null : orderIds.get(hold.orderCode().toUpperCase(Locale.ROOT)),
                hold.orderCode(), hold.variantId(), hold.variantSku(), hold.variantName(),
                hold.warehouseId(), hold.warehouseName(), hold.quantity(),
                hold.status() == ReservationStatus.PENDING ? Status.ACTIVE : Status.valueOf(hold.status().name()),
                hold.expiresAt(), hold.createdAt())));
    }

    private Pageable stablePage(Pageable pageable) {
        if (pageable.getOffset() > Integer.MAX_VALUE) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Reservation page offset exceeds 2147483647");
        }
        Sort sort = pageable.getSortOr(Sort.by(Sort.Direction.DESC, "createdAt"));
        if (sort.stream().anyMatch(order -> !Set.of("createdAt", "id").contains(order.getProperty()))) {
            throw new AppException(ErrorCode.BAD_REQUEST, "Reservations support sorting by createdAt and id");
        }
        if (sort.getOrderFor("id") == null) {
            sort = sort.and(Sort.by(Sort.Direction.DESC, "id"));
        }
        return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort);
    }
}
