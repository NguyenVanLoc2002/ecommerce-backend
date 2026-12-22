package com.locnguyen.ecommerce.domains.order.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.locnguyen.ecommerce.domains.shipment.enums.CancellationOperationStatus;
import com.locnguyen.ecommerce.domains.shipment.enums.ShipmentStatus;
import com.locnguyen.ecommerce.domains.carrier.dto.DeliveryEstimateResponse;
import com.locnguyen.ecommerce.domains.carrier.enums.CarrierProviderType;
import com.locnguyen.ecommerce.domains.order.enums.OrderStatus;
import com.locnguyen.ecommerce.domains.order.enums.PaymentMethod;
import com.locnguyen.ecommerce.domains.order.enums.PaymentStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import java.util.UUID;
@Getter
@Builder(toBuilder = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Order response — full order with items")
public class OrderResponse {

    private final UUID id;
    private final UUID replacementForOrderId;
    private final String orderCode;
    private final UUID customerId;
    private final String customerNameSnapshot;
    private final String customerEmailSnapshot;
    private final boolean customerSnapshotAvailable;
    private final String currentCustomerName;
    private final String currentCustomerEmail;
    private final Boolean currentCustomerProfileAvailable;
    private final OrderStatus status;
    private final PaymentMethod paymentMethod;
    private final PaymentStatus paymentStatus;

    // Only populated by admin order reads. Customer responses omit it.
    private final AdminFulfillment adminFulfillment;

    public record AdminFulfillment(ShipmentStatus shipmentStatus, CancellationOperationStatus cancellationStatus,
                                   boolean shipmentCreationEligible, String attention, String attentionReason) {}

    // Shipping address
    private final String receiverName;
    private final String receiverPhone;
    private final String shippingStreet;
    private final String shippingWard;
    private final String shippingDistrict;
    private final String shippingProvinceCode;
    private final String shippingWardCode;
    private final String shippingCity;
    private final String shippingPostalCode;

    // Selected checkout carrier snapshot
    private final UUID carrierId;
    private final String carrierCode;
    private final String carrierName;
    private final CarrierProviderType carrierProviderType;
    private final DeliveryEstimateResponse deliveryEstimate;

    // Pricing
    private final BigDecimal subTotal;
    private final BigDecimal discountAmount;
    private final BigDecimal shippingFee;
    private final FreeShippingSnapshot freeShippingSnapshot;

    public record FreeShippingSnapshot(int policyRevision, BigDecimal threshold, BigDecimal eligibleAmount,
                                       BigDecimal quotedFee) {}
    private final BigDecimal totalAmount;

    // Voucher
    private final String voucherCode;

    // Notes
    private final String customerNote;

    // Items
    private final List<OrderItemResponse> items;

    // Timestamps
    private final LocalDateTime createdAt;
}
