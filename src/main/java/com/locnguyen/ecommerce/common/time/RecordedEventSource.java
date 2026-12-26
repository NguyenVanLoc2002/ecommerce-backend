package com.locnguyen.ecommerce.common.time;

/** Explicit authoritative application transition, paired with the UTC instant (version 1). */
public enum RecordedEventSource {
    ORDER_CHECKOUT_V1,
    ORDER_EXCHANGE_V1,
    PAYMENT_COD_V1,
    PAYMENT_CAPTURE_V1,
    PAYMENT_CALLBACK_V1,
    PAYMENT_WEBHOOK_V1,
    REFUND_FINALIZE_V1
}
