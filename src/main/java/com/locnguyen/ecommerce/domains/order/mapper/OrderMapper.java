package com.locnguyen.ecommerce.domains.order.mapper;

import com.locnguyen.ecommerce.domains.order.dto.OrderItemResponse;
import com.locnguyen.ecommerce.domains.order.dto.OrderListItemResponse;
import com.locnguyen.ecommerce.domains.order.dto.OrderResponse;
import com.locnguyen.ecommerce.domains.order.entity.Order;
import com.locnguyen.ecommerce.domains.order.entity.OrderItem;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.util.List;

@Mapper(componentModel = "spring")
public interface OrderMapper {

    @Mapping(target = "customerId", source = "customerId")
    @Mapping(target = "customerSnapshotAvailable", expression = "java(order.getCustomerNameSnapshot() != null || order.getCustomerEmailSnapshot() != null)")
    @Mapping(target = "currentCustomerName", ignore = true)
    @Mapping(target = "currentCustomerEmail", ignore = true)
    @Mapping(target = "currentCustomerProfileAvailable", ignore = true)
    @Mapping(target = "adminFulfillment", ignore = true)
    OrderResponse toResponse(Order order);

    @Mapping(target = "variantId", source = "variant.id")
    @Mapping(target = "productId", source = "variant.product.id")
    @Mapping(target = "productSlug", source = "variant.product.slug")
    @Mapping(target = "brandName", source = "variant.product.brand.name")
    OrderItemResponse toItemResponse(OrderItem item);

    List<OrderItemResponse> toItemResponses(List<OrderItem> items);

    @Mapping(target = "totalItems", expression = "java(calculateTotalItems(order))")
    @Mapping(target = "itemsPreview", ignore = true)
    @Mapping(target = "remainingItemLines", ignore = true)
    OrderListItemResponse toListItemResponse(Order order);

    List<OrderListItemResponse> toListItemResponses(List<Order> orders);

    default int calculateTotalItems(Order order) {
        if (order.getItems() == null) return 0;
        return order.getItems().stream().mapToInt(OrderItem::getQuantity).sum();
    }
}
