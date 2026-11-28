package com.locnguyen.ecommerce.domains.order.service;

import com.locnguyen.ecommerce.common.config.AppProperties;
import com.locnguyen.ecommerce.common.exception.AppException;
import com.locnguyen.ecommerce.common.exception.ErrorCode;
import com.locnguyen.ecommerce.common.utils.RequestHashUtils;
import com.locnguyen.ecommerce.domains.order.dto.CreateOrderRequest;
import com.locnguyen.ecommerce.domains.order.entity.Order;
import com.locnguyen.ecommerce.domains.shippingpolicy.FreeShippingPolicyService.Progress;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
public class CheckoutPricingConfirmation {
    private final AppProperties properties;

    public boolean available() {
        return StringUtils.hasText(properties.getJwt().getSecret());
    }

    public boolean appliesTo(CreateOrderRequest request) {
        return request.getConfirmationToken() != null || properties.getCheckout().isConfirmationRequired();
    }

    public void requireToken(CreateOrderRequest request) {
        if (appliesTo(request) && !StringUtils.hasText(request.getConfirmationToken())) {
            throw changed();
        }
    }

    public String issue(UUID customerId, CreateOrderRequest request, Order order, Progress progress, List<String> taxTerms) {
        if (!available()) {
            if (properties.getCheckout().isConfirmationRequired()) {
                throw new IllegalStateException("Checkout confirmation signing key is not configured");
            }
            return null;
        }
        var lines = order.getItems().stream()
                .sorted(Comparator.comparing(item -> item.getVariant().getId()))
                .map(item -> new FinancialLine(item.getVariant().getId(), item.getQuantity(), amount(item.getUnitPrice()),
                        amount(item.getSalePrice()), amount(item.getLineTotal()), amount(item.getVoucherDiscountAmount())))
                .toList();
        var terms = new FinancialTerms(request.getShippingAddressId(), order.getCarrierId(),
                Objects.toString(order.getPaymentMethod(), ""), Objects.toString(order.getVoucherCode(), ""), lines,
                amount(order.getSubTotal()), amount(order.getDiscountAmount()), amount(order.getShippingFee()),
                order.getCarrierId() != null && progress != null && progress.qualified(),
                amount(order.getTotalAmount()), taxTerms);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(properties.getJwt().getSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(("checkout-pricing:v1:" + RequestHashUtils.hash(terms, customerId))
                    .getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Checkout confirmation signing failed", ex);
        }
    }

    public void verify(String supplied, String current) {
        if (supplied == null || current == null || !MessageDigest.isEqual(
                supplied.getBytes(StandardCharsets.UTF_8), current.getBytes(StandardCharsets.UTF_8))) {
            throw changed();
        }
    }

    public AppException changed() {
        return new AppException(ErrorCode.CHECKOUT_PRICE_CHANGED);
    }

    private static String amount(BigDecimal number) {
        return number == null ? null : number.stripTrailingZeros().toPlainString();
    }

    public record FinancialLine(UUID variantId, int quantity, String unitPrice, String salePrice, String gross, String discount) {}

    public record FinancialTerms(UUID addressId, UUID carrierId, String paymentMethod, String voucherCode,
            List<FinancialLine> lines, String subTotal, String discount, String fee, boolean freeShipping,
            String payable, List<String> taxTerms) {}
}
