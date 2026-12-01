package com.locnguyen.ecommerce.domains.returns;

import com.locnguyen.ecommerce.domains.customer.entity.Customer;
import com.locnguyen.ecommerce.domains.order.service.OrderService;
import com.locnguyen.ecommerce.domains.payment.service.PaymentRefundService;
import com.locnguyen.ecommerce.domains.returns.dto.CustomerReturnDetail;
import com.locnguyen.ecommerce.domains.returns.entity.OrderReturn;
import com.locnguyen.ecommerce.domains.returns.entity.ReturnDecision;
import com.locnguyen.ecommerce.domains.returns.enums.ReturnStatus;
import com.locnguyen.ecommerce.domains.returns.repository.OrderReturnRepository;
import com.locnguyen.ecommerce.domains.returns.repository.ReturnDecisionRepository;
import com.locnguyen.ecommerce.domains.returns.repository.ReturnHandlingRepository;
import com.locnguyen.ecommerce.domains.returns.service.ExchangeService;
import com.locnguyen.ecommerce.domains.returns.service.impl.OrderReturnServiceImpl;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderReturnServiceTest {
    @Mock private OrderService orderService;
    @Mock private OrderReturnRepository returnRepository;
    @Mock private ReturnDecisionRepository decisionRepository;
    @Mock private ReturnHandlingRepository handlingRepository;
    @Mock private PaymentRefundService paymentRefundService;
    @Mock private ExchangeService exchangeService;
    @InjectMocks private OrderReturnServiceImpl service;

    @ParameterizedTest
    @EnumSource(value = ReturnStatus.class, names = {"APPROVED", "REJECTED"})
    void getForCustomer_ordersVerificationBeforeReviewWhenTimestampsMatch(ReturnStatus reviewStatus) {
        UUID orderId = UUID.randomUUID();
        UUID returnId = UUID.randomUUID();
        LocalDateTime timestamp = LocalDateTime.of(2026, 1, 1, 12, 0);
        OrderReturn entry = new OrderReturn();
        entry.setOrderId(orderId);
        entry.setStatus(reviewStatus);
        ReflectionTestUtils.setField(entry, "createdAt", timestamp);
        when(returnRepository.findById(returnId)).thenReturn(Optional.of(entry));

        ReturnDecision verification = decision(ReturnStatus.PENDING_DELIVERY_VERIFICATION, ReturnStatus.REQUESTED, timestamp);
        ReturnDecision review = decision(ReturnStatus.REQUESTED, reviewStatus, timestamp);
        when(decisionRepository.findAllByReturnIdOrderByCreatedAtAsc(returnId)).thenReturn(List.of(review, verification));

        assertThat(service.getForCustomer(orderId, returnId, new Customer()).timeline())
                .containsExactly(
                        new CustomerReturnDetail.Event(ReturnStatus.PENDING_DELIVERY_VERIFICATION, timestamp),
                        new CustomerReturnDetail.Event(ReturnStatus.REQUESTED, timestamp),
                        new CustomerReturnDetail.Event(reviewStatus, timestamp));
    }

    private ReturnDecision decision(ReturnStatus previous, ReturnStatus next, LocalDateTime createdAt) {
        ReturnDecision decision = new ReturnDecision();
        decision.setPreviousStatus(previous);
        decision.setNextStatus(next);
        ReflectionTestUtils.setField(decision, "createdAt", createdAt);
        return decision;
    }
}
