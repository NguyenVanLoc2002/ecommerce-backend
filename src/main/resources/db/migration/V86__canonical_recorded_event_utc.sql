-- FIN-01: prospective canonical recorded events, not actual provider/transfer time.
-- Signed BIGINT UTC epoch microseconds, no timezone conversion or database defaults.
-- NULL pair = no trustworthy UTC provenance. Do not backfill legacy records.
ALTER TABLE orders
    ADD COLUMN creation_recorded_at_utc_us BIGINT NULL,
    ADD COLUMN creation_recorded_source VARCHAR(40) NULL,
    ADD CONSTRAINT ck_orders_creation_recorded_pair CHECK (
        (creation_recorded_at_utc_us IS NULL AND creation_recorded_source IS NULL)
        OR (creation_recorded_at_utc_us IS NOT NULL AND creation_recorded_source IS NOT NULL
            AND BINARY creation_recorded_source IN ('ORDER_CHECKOUT_V1','ORDER_EXCHANGE_V1'))
    );
ALTER TABLE payments
    ADD COLUMN collection_recorded_at_utc_us BIGINT NULL,
    ADD COLUMN collection_recorded_source VARCHAR(40) NULL,
    ADD CONSTRAINT ck_payments_collection_recorded_pair CHECK (
        (collection_recorded_at_utc_us IS NULL AND collection_recorded_source IS NULL)
        OR (collection_recorded_at_utc_us IS NOT NULL AND collection_recorded_source IS NOT NULL
            AND BINARY collection_recorded_source IN ('PAYMENT_COD_V1','PAYMENT_CAPTURE_V1','PAYMENT_CALLBACK_V1','PAYMENT_WEBHOOK_V1'))
    );
ALTER TABLE payment_refunds
    ADD COLUMN completion_recorded_at_utc_us BIGINT NULL,
    ADD COLUMN completion_recorded_source VARCHAR(40) NULL,
    ADD CONSTRAINT ck_refunds_completion_recorded_pair CHECK (
        (completion_recorded_at_utc_us IS NULL AND completion_recorded_source IS NULL)
        OR (completion_recorded_at_utc_us IS NOT NULL AND completion_recorded_source IS NOT NULL
            AND BINARY completion_recorded_source = 'REFUND_FINALIZE_V1')
    );

DELIMITER $$
CREATE TRIGGER order_creation_recorded_immutable BEFORE UPDATE ON orders FOR EACH ROW
BEGIN
    IF NOT (NEW.creation_recorded_at_utc_us <=> OLD.creation_recorded_at_utc_us)
        OR NOT (BINARY NEW.creation_recorded_source <=> BINARY OLD.creation_recorded_source) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Order creation recorded event immutable';
    END IF;
END$$
CREATE TRIGGER payment_collection_recorded_insert BEFORE INSERT ON payments FOR EACH ROW
BEGIN
    IF NEW.collection_recorded_at_utc_us IS NOT NULL OR NEW.collection_recorded_source IS NOT NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Payment collection must be a canonical transition';
    END IF;
END$$
CREATE TRIGGER payment_collection_recorded_immutable BEFORE UPDATE ON payments FOR EACH ROW
BEGIN
    IF NOT (NEW.collection_recorded_at_utc_us <=> OLD.collection_recorded_at_utc_us)
        OR NOT (BINARY NEW.collection_recorded_source <=> BINARY OLD.collection_recorded_source) THEN
        IF OLD.collection_recorded_at_utc_us IS NOT NULL OR OLD.collection_recorded_source IS NOT NULL
            OR OLD.paid_at IS NOT NULL OR OLD.status IN ('PAID','PARTIALLY_REFUNDED','REFUNDED')
            OR NEW.status <> 'PAID' OR NEW.paid_at IS NULL
            OR NEW.collection_recorded_at_utc_us IS NULL OR NEW.collection_recorded_source IS NULL THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Payment collection recorded event immutable or not authoritative';
        END IF;
    END IF;
END$$
CREATE TRIGGER refund_completion_recorded_insert BEFORE INSERT ON payment_refunds FOR EACH ROW
    FOLLOWS independent_refund_insert_guard
BEGIN
    IF NEW.completion_recorded_at_utc_us IS NOT NULL OR NEW.completion_recorded_source IS NOT NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Refund completion must be a canonical transition';
    END IF;
END$$
CREATE TRIGGER refund_completion_recorded_immutable BEFORE UPDATE ON payment_refunds FOR EACH ROW
    FOLLOWS independent_refund_update_guard
BEGIN
    IF NOT (NEW.completion_recorded_at_utc_us <=> OLD.completion_recorded_at_utc_us)
        OR NOT (BINARY NEW.completion_recorded_source <=> BINARY OLD.completion_recorded_source) THEN
        IF OLD.completion_recorded_at_utc_us IS NOT NULL OR OLD.completion_recorded_source IS NOT NULL
            OR OLD.refunded_at IS NOT NULL OR OLD.status = 'COMPLETED'
            OR NEW.status <> 'COMPLETED' OR NEW.refunded_at IS NULL
            OR NEW.completion_recorded_at_utc_us IS NULL OR NEW.completion_recorded_source IS NULL THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Refund completion recorded event immutable or not authoritative';
        END IF;
    END IF;
END$$
DELIMITER ;
