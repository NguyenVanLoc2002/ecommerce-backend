package com.locnguyen.ecommerce.domains.order.service;

import com.locnguyen.ecommerce.domains.order.repository.OrderRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class OrderPurchaseHistory {
    private final OrderRepository orders;

    public long countCompletedByCustomerId(UUID customerId) {
        return orders.countCompletedByCustomerId(customerId);
    }
}
