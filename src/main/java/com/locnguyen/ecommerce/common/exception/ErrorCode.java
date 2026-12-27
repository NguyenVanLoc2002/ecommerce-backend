package com.locnguyen.ecommerce.common.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * Centralised error codes for the entire application.
 * Each code maps to an HTTP status and a default user-facing message.
 */
@Getter
public enum ErrorCode {

    // ─── General ────────────────────────────────────────────────────────────
    SUCCESS(HttpStatus.OK, "SUCCESS", "Request processed successfully"),
    BAD_REQUEST(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "Bad request"),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Unauthorized"),
    FORBIDDEN(HttpStatus.FORBIDDEN, "FORBIDDEN", "Access denied"),
    NOT_FOUND(HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found"),
    VALIDATION_ERROR(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR", "Validation failed"),
    CONFLICT(HttpStatus.CONFLICT, "CONFLICT", "Resource conflict"),
    CONCURRENT_MODIFICATION(HttpStatus.CONFLICT, "CONCURRENT_MODIFICATION",
            "Resource was modified concurrently. Please reload and retry."),
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_SERVER_ERROR",
            "An internal error occurred. Please try again later."),

    LOYALTY_INACTIVE(HttpStatus.UNPROCESSABLE_ENTITY, "LOYALTY_INACTIVE", "Loyalty program or reward is inactive"),
    LOYALTY_OUTSIDE_PILOT(HttpStatus.UNPROCESSABLE_ENTITY, "LOYALTY_OUTSIDE_PILOT", "Delivery address is outside the Loyalty pilot area"),
    LOYALTY_STOCK_EXHAUSTED(HttpStatus.UNPROCESSABLE_ENTITY, "LOYALTY_STOCK_EXHAUSTED", "No rewards are available"),
    LOYALTY_LIMIT_REACHED(HttpStatus.UNPROCESSABLE_ENTITY, "LOYALTY_LIMIT_REACHED", "Reward limit reached"),
    LOYALTY_INSUFFICIENT_POINTS(HttpStatus.UNPROCESSABLE_ENTITY, "LOYALTY_INSUFFICIENT_POINTS", "Insufficient available points"),
    LOYALTY_RECOVERY_PENDING(HttpStatus.UNPROCESSABLE_ENTITY, "LOYALTY_RECOVERY_PENDING", "Points recovery is pending"),
    LOYALTY_INVALID_TRANSITION(HttpStatus.CONFLICT, "LOYALTY_INVALID_TRANSITION", "Redemption or adjustment state does not permit this action"),
    LOYALTY_CLAIM_WINDOW_EXPIRED(HttpStatus.UNPROCESSABLE_ENTITY, "LOYALTY_CLAIM_WINDOW_EXPIRED", "The claim window has expired"),

    // ─── Auth ────────────────────────────────────────────────────────────────
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS",
            "Invalid email or password"),
    TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "TOKEN_EXPIRED", "Token has expired"),
    TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "TOKEN_INVALID", "Token is invalid"),
    REFRESH_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "REFRESH_TOKEN_INVALID",
            "Refresh token is invalid or expired"),
    TOKEN_BLACKLISTED(HttpStatus.UNAUTHORIZED, "TOKEN_BLACKLISTED",
            "Token has been invalidated — please log in again"),
    ACCOUNT_DISABLED(HttpStatus.FORBIDDEN, "ACCOUNT_DISABLED",
            "Your account has been disabled"),
    ACCOUNT_ALREADY_EXISTS(HttpStatus.CONFLICT, "ACCOUNT_ALREADY_EXISTS",
            "An account with this email already exists"),

    // ─── User / Customer ────────────────────────────────────────────────────
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found"),
    CUSTOMER_NOT_FOUND(HttpStatus.NOT_FOUND, "CUSTOMER_NOT_FOUND", "Customer not found"),
    EMAIL_ALREADY_EXISTS(HttpStatus.CONFLICT, "EMAIL_ALREADY_EXISTS",
            "Email is already registered"),
    PHONE_ALREADY_EXISTS(HttpStatus.CONFLICT, "PHONE_ALREADY_EXISTS",
            "Phone number is already registered"),

    // ─── Address ────────────────────────────────────────────────────────────
    ADDRESS_NOT_FOUND(HttpStatus.NOT_FOUND, "ADDRESS_NOT_FOUND", "Address not found"),

    // ─── Catalog ────────────────────────────────────────────────────────────
    CATEGORY_NOT_FOUND(HttpStatus.NOT_FOUND, "CATEGORY_NOT_FOUND", "Category not found"),
    BRAND_NOT_FOUND(HttpStatus.NOT_FOUND, "BRAND_NOT_FOUND", "Brand not found"),
    SLUG_ALREADY_EXISTS(HttpStatus.CONFLICT, "SLUG_ALREADY_EXISTS",
            "Slug is already in use"),

    // ─── Product ────────────────────────────────────────────────────────────
    PRODUCT_BADGE_CODE_ALREADY_EXISTS(HttpStatus.CONFLICT, "PRODUCT_BADGE_CODE_ALREADY_EXISTS", "Product badge code already exists"),
    PRODUCT_NOT_FOUND(HttpStatus.NOT_FOUND, "PRODUCT_NOT_FOUND", "Product not found"),
    PRODUCT_MEDIA_NOT_FOUND(HttpStatus.NOT_FOUND, "PRODUCT_MEDIA_NOT_FOUND", "Product media not found"),
    STORAGE_OBJECT_NOT_FOUND(HttpStatus.NOT_FOUND, "STORAGE_OBJECT_NOT_FOUND", "Uploaded object not found"),
    STORAGE_ASSET_NOT_VERIFIED(HttpStatus.UNPROCESSABLE_ENTITY, "STORAGE_ASSET_NOT_VERIFIED", "Uploaded asset is not verified"),
    STORAGE_METADATA_MISMATCH(HttpStatus.UNPROCESSABLE_ENTITY, "STORAGE_METADATA_MISMATCH", "Uploaded object metadata does not match the request"),
    STORAGE_OPERATION_FAILED(HttpStatus.UNPROCESSABLE_ENTITY, "STORAGE_OPERATION_FAILED", "Storage operation failed"),
    STORAGE_CONFIGURATION_INVALID(HttpStatus.SERVICE_UNAVAILABLE, "STORAGE_CONFIGURATION_INVALID", "Storage configuration is invalid"),
    PRIVATE_ASSET_CONFLICT(HttpStatus.CONFLICT, "PRIVATE_ASSET_CONFLICT", "Private asset operation conflicts with its current state"),
    PRIVATE_ASSET_QUOTA_EXCEEDED(HttpStatus.UNPROCESSABLE_ENTITY, "PRIVATE_ASSET_QUOTA_EXCEEDED", "Private upload quota exceeded"),
    PRODUCT_INACTIVE(HttpStatus.UNPROCESSABLE_ENTITY, "PRODUCT_INACTIVE",
            "Product is currently inactive"),

    // ─── Product Variant ────────────────────────────────────────────────────
    PRODUCT_VARIANT_NOT_FOUND(HttpStatus.NOT_FOUND, "PRODUCT_VARIANT_NOT_FOUND",
            "Product variant not found"),
    PRODUCT_VARIANT_INACTIVE(HttpStatus.UNPROCESSABLE_ENTITY, "PRODUCT_VARIANT_INACTIVE",
            "Product variant is currently inactive"),
    SKU_ALREADY_EXISTS(HttpStatus.CONFLICT, "SKU_ALREADY_EXISTS",
            "SKU is already in use"),
    BARCODE_ALREADY_EXISTS(HttpStatus.CONFLICT, "BARCODE_ALREADY_EXISTS",
            "Barcode is already in use"),
    VARIANT_INVALID_PRICE(HttpStatus.UNPROCESSABLE_ENTITY, "VARIANT_INVALID_PRICE",
            "Variant prices are invalid"),
    VARIANT_INVALID_WEIGHT(HttpStatus.UNPROCESSABLE_ENTITY, "VARIANT_INVALID_WEIGHT",
            "Variant weight must be greater than 0 when provided"),
    VARIANT_ATTRIBUTE_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "VARIANT_ATTRIBUTE_INVALID",
            "Variant attributes are invalid"),
    VARIANT_COMBINATION_DUPLICATE(HttpStatus.CONFLICT, "VARIANT_COMBINATION_DUPLICATE",
            "Another variant with this attribute combination already exists for this product"),

    // ─── Product Attribute ─────────────────────────────────────────────────
    PRODUCT_ATTRIBUTE_NOT_FOUND(HttpStatus.NOT_FOUND, "PRODUCT_ATTRIBUTE_NOT_FOUND",
            "Product attribute not found"),
    PRODUCT_ATTRIBUTE_VALUE_NOT_FOUND(HttpStatus.NOT_FOUND, "PRODUCT_ATTRIBUTE_VALUE_NOT_FOUND",
            "Product attribute value not found"),
    PRODUCT_ATTRIBUTE_CODE_ALREADY_EXISTS(HttpStatus.CONFLICT, "PRODUCT_ATTRIBUTE_CODE_ALREADY_EXISTS",
            "Product attribute code is already in use"),
    PRODUCT_ATTRIBUTE_VALUE_ALREADY_EXISTS(HttpStatus.CONFLICT, "PRODUCT_ATTRIBUTE_VALUE_ALREADY_EXISTS",
            "Attribute value already exists for this attribute"),
    PRODUCT_ATTRIBUTE_VALUE_IN_USE(HttpStatus.CONFLICT, "PRODUCT_ATTRIBUTE_VALUE_IN_USE",
            "Attribute value is currently used by one or more variants"),

    // ─── Inventory ──────────────────────────────────────────────────────────
    INVENTORY_EXPORT_LIMIT_EXCEEDED(HttpStatus.UNPROCESSABLE_ENTITY, "INVENTORY_EXPORT_LIMIT_EXCEEDED",
            "Inventory export exceeds the synchronous row limit. Narrow the scope and retry."),
    INVENTORY_NOT_FOUND(HttpStatus.NOT_FOUND, "INVENTORY_NOT_FOUND",
            "Inventory record not found"),
    INVENTORY_NOT_ENOUGH(HttpStatus.UNPROCESSABLE_ENTITY, "INVENTORY_NOT_ENOUGH",
            "Insufficient inventory for this variant"),
    VARIANT_OUT_OF_STOCK(HttpStatus.UNPROCESSABLE_ENTITY, "VARIANT_OUT_OF_STOCK",
            "This variant is out of stock"),
    STOCK_RESERVATION_FAILED(HttpStatus.UNPROCESSABLE_ENTITY, "STOCK_RESERVATION_FAILED",
            "Failed to reserve stock — please try again"),
    WAREHOUSE_NOT_FOUND(HttpStatus.NOT_FOUND, "WAREHOUSE_NOT_FOUND",
            "Warehouse not found"),

    // ─── Cart ────────────────────────────────────────────────────────────────
    CART_NOT_FOUND(HttpStatus.NOT_FOUND, "CART_NOT_FOUND", "Cart not found"),
    CART_ITEM_NOT_FOUND(HttpStatus.NOT_FOUND, "CART_ITEM_NOT_FOUND",
            "Cart item not found"),
    CART_ITEM_QUANTITY_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "CART_ITEM_QUANTITY_INVALID",
            "Cart item quantity must be greater than 0"),

    // ─── Order ──────────────────────────────────────────────────────────────
    RETURN_REFUND_REVIEW_REQUIRED(HttpStatus.CONFLICT, "RETURN_REFUND_REVIEW_REQUIRED", "Refund requires historical reconciliation"),
    RETURN_NOT_FOUND(HttpStatus.NOT_FOUND, "RETURN_NOT_FOUND", "Return request not found"),
    RETURN_DECISION_INVALID(HttpStatus.CONFLICT, "RETURN_DECISION_INVALID", "Invalid return decision"),
    RETURN_NOT_ELIGIBLE(HttpStatus.UNPROCESSABLE_ENTITY, "RETURN_NOT_ELIGIBLE", "The order is not eligible for a return"),
    RETURN_QUANTITY_UNAVAILABLE(HttpStatus.CONFLICT, "RETURN_QUANTITY_UNAVAILABLE", "The requested quantity is unavailable for return"),

    ORDER_NOT_FOUND(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found"),
    ORDER_STATUS_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "ORDER_STATUS_INVALID",
            "Invalid order status transition"),
    ORDER_CANNOT_CANCEL(HttpStatus.UNPROCESSABLE_ENTITY, "ORDER_CANNOT_CANCEL",
            "Order cannot be cancelled at its current status"),
    ORDER_CANNOT_COMPLETE(HttpStatus.UNPROCESSABLE_ENTITY, "ORDER_CANNOT_COMPLETE",
            "Order cannot be completed at its current status"),
    ORDER_EMPTY(HttpStatus.UNPROCESSABLE_ENTITY, "ORDER_EMPTY",
            "Order must contain at least one item"),

    // ─── Payment ────────────────────────────────────────────────────────────
    PAYMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND", "Payment not found"),
    PAYMENT_FAILED(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_FAILED",
            "Payment processing failed"),
    PAYMENT_ALREADY_PROCESSED(HttpStatus.CONFLICT, "PAYMENT_ALREADY_PROCESSED",
            "Payment has already been processed"),
    PAYMENT_CALLBACK_INVALID(HttpStatus.BAD_REQUEST, "PAYMENT_CALLBACK_INVALID",
            "Invalid payment callback received"),
    PAYMENT_REFUND_NOT_FOUND(HttpStatus.NOT_FOUND, "PAYMENT_REFUND_NOT_FOUND",
            "Refund record not found"),
    PAYMENT_REFUND_AMOUNT_EXCEEDED(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_REFUND_AMOUNT_EXCEEDED",
            "Refund amount exceeds the remaining refundable amount"),
    PAYMENT_REFUND_INVALID_STATUS(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_REFUND_INVALID_STATUS",
            "Payment must be PAID before a refund can be initiated"),
    PAYMENT_WEBHOOK_SIGNATURE_INVALID(HttpStatus.BAD_REQUEST, "PAYMENT_WEBHOOK_SIGNATURE_INVALID",
            "Webhook signature verification failed"),
    PAYMENT_PROVIDER_NOT_SUPPORTED(HttpStatus.BAD_REQUEST, "PAYMENT_PROVIDER_NOT_SUPPORTED",
            "Payment provider is not supported"),
    PAYMENT_CONFIG_MISSING(HttpStatus.NOT_FOUND, "PAYMENT_CONFIG_MISSING",
            "Payment provider configuration is missing or incomplete"),
    PAYMENT_CONFIG_DISABLED(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_CONFIG_DISABLED",
            "Payment provider configuration is disabled"),
    PAYMENT_CURRENCY_UNSUPPORTED(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_CURRENCY_UNSUPPORTED",
            "Order currency is not supported by this payment provider"),
    CARRIER_NOT_FOUND(HttpStatus.NOT_FOUND, "CARRIER_NOT_FOUND", "Carrier not found"),
    CARRIER_CONFIG_MISSING(HttpStatus.NOT_FOUND, "CARRIER_CONFIG_MISSING",
            "Carrier configuration is missing or disabled"),
    CARRIER_CONFIG_DISABLED(HttpStatus.UNPROCESSABLE_ENTITY, "CARRIER_CONFIG_DISABLED",
            "Carrier configuration is disabled"),
    CARRIER_REQUEST_FAILED(HttpStatus.UNPROCESSABLE_ENTITY, "CARRIER_REQUEST_FAILED",
            "Carrier request failed"),
    CARRIER_WEBHOOK_SIGNATURE_INVALID(HttpStatus.BAD_REQUEST, "CARRIER_WEBHOOK_SIGNATURE_INVALID",
            "Carrier webhook signature verification failed"),
    CARRIER_PROVIDER_STATUS_UNKNOWN(HttpStatus.UNPROCESSABLE_ENTITY, "CARRIER_PROVIDER_STATUS_UNKNOWN",
            "Carrier provider returned an unknown status"),
    CARRIER_PROVIDER_NOT_SUPPORTED(HttpStatus.BAD_REQUEST, "CARRIER_PROVIDER_NOT_SUPPORTED",
            "Carrier provider is not supported"),

    // ─── Promotion / Voucher ────────────────────────────────────────────────
    VOUCHER_NOT_FOUND(HttpStatus.NOT_FOUND, "VOUCHER_NOT_FOUND", "Voucher not found"),
    VOUCHER_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "VOUCHER_INVALID",
            "Voucher is invalid"),
    VOUCHER_EXPIRED(HttpStatus.UNPROCESSABLE_ENTITY, "VOUCHER_EXPIRED",
            "Voucher has expired"),
    VOUCHER_USAGE_LIMIT_EXCEEDED(HttpStatus.UNPROCESSABLE_ENTITY, "VOUCHER_USAGE_LIMIT_EXCEEDED",
            "Voucher usage limit has been reached"),
    VOUCHER_NOT_APPLICABLE(HttpStatus.UNPROCESSABLE_ENTITY, "VOUCHER_NOT_APPLICABLE",
            "Voucher is not applicable to this order"),
    VOUCHER_MIN_ORDER_NOT_MET(HttpStatus.UNPROCESSABLE_ENTITY, "VOUCHER_MIN_ORDER_NOT_MET",
            "Order amount does not meet the minimum required for this voucher"),
    VOUCHER_CODE_ALREADY_EXISTS(HttpStatus.CONFLICT, "VOUCHER_CODE_ALREADY_EXISTS",
            "Voucher code is already in use"),
    VOUCHER_USER_LIMIT_EXCEEDED(HttpStatus.UNPROCESSABLE_ENTITY, "VOUCHER_USER_LIMIT_EXCEEDED",
            "You have reached the per-user usage limit for this voucher"),
    PROMOTION_NOT_FOUND(HttpStatus.NOT_FOUND, "PROMOTION_NOT_FOUND",
            "Promotion not found"),
    PROMOTION_RULE_NOT_FOUND(HttpStatus.NOT_FOUND, "PROMOTION_RULE_NOT_FOUND",
            "Promotion rule not found"),

    // ─── Shipment / Invoice ─────────────────────────────────────────────────
    SHIPMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "SHIPMENT_NOT_FOUND", "Shipment not found"),
    SHIPMENT_ALREADY_EXISTS(HttpStatus.CONFLICT, "SHIPMENT_ALREADY_EXISTS",
            "A shipment already exists for this order"),
    SHIPMENT_PROVIDER_ORDER_NOT_FOUND(HttpStatus.NOT_FOUND, "SHIPMENT_PROVIDER_ORDER_NOT_FOUND",
            "Shipment provider order was not found"),
    SHIPMENT_STATUS_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "SHIPMENT_STATUS_INVALID",
            "Invalid shipment status transition"),
    INVOICE_NOT_FOUND(HttpStatus.NOT_FOUND, "INVOICE_NOT_FOUND", "Invoice not found"),
    INVOICE_ALREADY_EXISTS(HttpStatus.CONFLICT, "INVOICE_ALREADY_EXISTS",
            "An invoice already exists for this order"),
    INVOICE_STATUS_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "INVOICE_STATUS_INVALID",
            "Invalid invoice status or transition"),

    // ─── Review ─────────────────────────────────────────────────────────────
    REVIEW_NOT_FOUND(HttpStatus.NOT_FOUND, "REVIEW_NOT_FOUND", "Review not found"),
    REVIEW_NOT_ELIGIBLE(HttpStatus.UNPROCESSABLE_ENTITY, "REVIEW_NOT_ELIGIBLE",
            "You can only review products from completed orders"),
    REVIEW_ALREADY_EXISTS(HttpStatus.CONFLICT, "REVIEW_ALREADY_EXISTS",
            "You have already reviewed this product"),
    REVIEW_ALREADY_MODERATED(HttpStatus.CONFLICT, "REVIEW_ALREADY_MODERATED",
            "Review has already been moderated"),

    // ─── Notification ───────────────────────────────────────────────────────
    NOTIFICATION_NOT_FOUND(HttpStatus.NOT_FOUND, "NOTIFICATION_NOT_FOUND",
            "Notification not found"),

    // ─── OTP / Password Reset ───────────────────────────────────────────────
    OTP_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "OTP_INVALID", "OTP is invalid"),
    OTP_EXPIRED(HttpStatus.UNPROCESSABLE_ENTITY, "OTP_EXPIRED", "OTP has expired"),
    OTP_USED(HttpStatus.CONFLICT, "OTP_USED", "OTP has already been used"),
    OTP_TOO_MANY_ATTEMPTS(HttpStatus.TOO_MANY_REQUESTS, "OTP_TOO_MANY_ATTEMPTS",
            "Too many OTP attempts"),
    OTP_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "OTP_RATE_LIMITED",
            "Too many OTP requests, please wait"),
    PASSWORD_MISMATCH(HttpStatus.UNPROCESSABLE_ENTITY, "PASSWORD_MISMATCH",
            "Passwords do not match"),
    CURRENT_PASSWORD_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "CURRENT_PASSWORD_INVALID",
            "Current password is incorrect"),
    RESET_TOKEN_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "RESET_TOKEN_INVALID",
            "Reset token is invalid"),
    RESET_TOKEN_EXPIRED(HttpStatus.UNPROCESSABLE_ENTITY, "RESET_TOKEN_EXPIRED",
            "Reset token has expired"),
    PASSWORD_POLICY_VIOLATED(HttpStatus.UNPROCESSABLE_ENTITY, "PASSWORD_POLICY_VIOLATED",
            "Password does not meet the required policy"),
    PASSWORD_REUSED(HttpStatus.UNPROCESSABLE_ENTITY, "PASSWORD_REUSED",
            "New password must be different from the current password"),
    CSRF_TOKEN_INVALID(HttpStatus.FORBIDDEN, "CSRF_TOKEN_INVALID",
            "CSRF token is missing or invalid"),

    // ─── Idempotency ────────────────────────────────────────────────────────
    CHECKOUT_PRICE_CHANGED(HttpStatus.CONFLICT, "CHECKOUT_PRICE_CHANGED",
            "Checkout totals or discounts changed. Refresh the preview and confirm again."),
    IDEMPOTENCY_KEY_REQUIRED(HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_REQUIRED",
            "Idempotency-Key header is required for this operation"),
    IDEMPOTENCY_KEY_TOO_LONG(HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_TOO_LONG",
            "Idempotency-Key must not exceed 100 characters"),
    IDEMPOTENCY_KEY_CONFLICT(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_CONFLICT",
            "Idempotency-Key was used with a different request payload"),
    IDEMPOTENCY_REQUEST_IN_PROGRESS(HttpStatus.CONFLICT, "IDEMPOTENCY_REQUEST_IN_PROGRESS",
            "A request with this Idempotency-Key is already in progress"),
    IDEMPOTENCY_REPLAY_NOT_AVAILABLE(HttpStatus.CONFLICT, "IDEMPOTENCY_REPLAY_NOT_AVAILABLE",
            "Idempotency replay is not available for this operation");

    // ────────────────────────────────────────────────────────────────────────

    private final HttpStatus httpStatus;
    private final String code;
    private final String defaultMessage;

    ErrorCode(HttpStatus httpStatus, String code, String defaultMessage) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.defaultMessage = defaultMessage;
    }
}
