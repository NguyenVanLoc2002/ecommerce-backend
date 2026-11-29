package com.locnguyen.ecommerce.domains.order.specification;

import com.locnguyen.ecommerce.domains.order.dto.OrderFilter;
import com.locnguyen.ecommerce.domains.order.entity.Order;
import com.locnguyen.ecommerce.domains.order.entity.OrderItem;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Locale;
import java.util.UUID;

public final class CustomerOrderHistorySpecification {

    private CustomerOrderHistorySpecification() {
    }

    public static Specification<Order> ownedOrders(UUID customerId, OrderFilter filter) {
        return (order, query, builder) -> {
            var conditions = new ArrayList<Predicate>();
            conditions.add(builder.equal(order.get("customer").get("id"), customerId));
            if (filter.getStatus() != null) {
                conditions.add(builder.equal(order.get("status"), filter.getStatus()));
            }
            if (filter.getStatuses() != null && !filter.getStatuses().isEmpty()) {
                conditions.add(order.get("status").in(filter.getStatuses()));
            }
            if (filter.getCreatedFrom() != null) {
                conditions.add(builder.greaterThanOrEqualTo(
                        order.<LocalDateTime>get("createdAt"), filter.getCreatedFrom().atStartOfDay()));
            }
            if (filter.getKeyword() != null && !filter.getKeyword().isBlank()) {
                String keyword = filter.getKeyword().strip().toLowerCase(Locale.ROOT);
                String pattern = "%" + keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
                var matchingItem = query.subquery(UUID.class);
                var item = matchingItem.from(OrderItem.class);
                matchingItem.select(item.get("id")).where(
                        builder.equal(item.get("order").get("id"), order.get("id")),
                        builder.like(builder.lower(item.get("productName")), pattern, '!'));
                conditions.add(builder.or(
                        builder.like(builder.lower(order.get("orderCode")), pattern, '!'),
                        builder.exists(matchingItem)));
            }
            return builder.and(conditions.toArray(Predicate[]::new));
        };
    }
}
