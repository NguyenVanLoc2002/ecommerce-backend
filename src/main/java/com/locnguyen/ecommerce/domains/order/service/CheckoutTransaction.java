package com.locnguyen.ecommerce.domains.order.service;

import com.locnguyen.ecommerce.domains.order.dto.OrderResponse;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CheckoutTransaction {
    @Transactional
    public OrderResponse execute(Supplier<OrderResponse> operation) {
        return operation.get();
    }
}
