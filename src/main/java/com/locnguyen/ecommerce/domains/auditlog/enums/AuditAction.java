package com.locnguyen.ecommerce.domains.auditlog.enums;

/**
 * All auditable business events in the system.
 *
 * <p>Naming convention: {@code <ENTITY>_<VERB>} — keeps event names self-describing
 * without needing to join on the {@code entity_type} column.
 */
public enum AuditAction {

    // ─── Auth ────────────────────────────────────────────────────────────────
    LOGIN_SUCCESS,
    LOGIN_FAILURE,
    LOGOUT,
    TOKEN_REFRESH,
    PASSWORD_RESET_REQUESTED,
    PASSWORD_RESET_SUCCESS,
    PASSWORD_CHANGE_SUCCESS,

    // ─── User ────────────────────────────────────────────────────────────────
    USER_REGISTERED,
    USER_CREATED,
    USER_UPDATED,
    USER_DISABLED,
    USER_ENABLED,
    STAFF_PERMISSION_OVERRIDE_CHANGED,
    STAFF_ROLE_PERMISSION_CHANGED,
    STAFF_WAREHOUSE_ASSIGNMENT_CHANGED,

    // ─── Customer ────────────────────────────────────────────────────────────
    CUSTOMER_UPDATED,
    CUSTOMER_STATUS_CHANGED,
    CUSTOMER_DELETED,

    // ─── Product ─────────────────────────────────────────────────────────────
    PRODUCT_CREATED,
    PRODUCT_UPDATED,
    PRODUCT_PUBLISHED,
    PRODUCT_DELETED,

    // ─── Category ────────────────────────────────────────────────────────────
    CATEGORY_CREATED,
    CATEGORY_UPDATED,
    CATEGORY_DELETED,

    // ─── Brand ───────────────────────────────────────────────────────────────
    BRAND_CREATED,
    BRAND_UPDATED,
    BRAND_DELETED,
    CARRIER_CREATED,
    CARRIER_UPDATED,
    CARRIER_CONFIG_UPDATED,
    CARRIER_STATUS_CHANGED,

    // ─── Order ───────────────────────────────────────────────────────────────
    ORDER_CREATED,
    ORDER_CONFIRMED,
    ORDER_PROCESSING,
    ORDER_SHIPPED,
    ORDER_DELIVERED,
    ORDER_CANCELLED,
    ORDER_CANCELLATION_REQUESTED,
    ORDER_CANCELLATION_RECONCILED,
    ORDER_COMPLETED,

    // ─── Payment ─────────────────────────────────────────────────────────────
    PAYMENT_CREATED,
    PAYMENT_COD_COMPLETED,
    PAYMENT_CALLBACK_SUCCESS,
    PAYMENT_CALLBACK_FAILED,

    // ─── Inventory ───────────────────────────────────────────────────────────
    INVENTORY_ADJUSTED,

    // ─── Voucher / Promotion ─────────────────────────────────────────────────
    PROMOTION_CREATED,
    PROMOTION_UPDATED,
    PROMOTION_DELETED,
    VOUCHER_CREATED,
    VOUCHER_UPDATED,
    VOUCHER_APPLIED,
    VOUCHER_RELEASED,

    // ─── Shipment / Invoice ──────────────────────────────────────────────────
    SHIPMENT_CREATED,
    SHIPMENT_CARRIER_OVERRIDDEN,
    SHIPMENT_BOOKING_RECONCILED,
    SHIPMENT_STATUS_UPDATED,
    INVOICE_GENERATED,
    INVOICE_STATUS_UPDATED,

    // ─── Review ──────────────────────────────────────────────────────────────
    REVIEW_SUBMITTED,
    REVIEW_APPROVED,
    REVIEW_REJECTED
}
