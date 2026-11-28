CREATE TABLE shop_free_shipping_policy (
    id TINYINT NOT NULL PRIMARY KEY,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    threshold DECIMAL(18,0) NULL,
    revision INT NOT NULL DEFAULT 0,
    updated_by VARCHAR(254) NULL,
    updated_at TIMESTAMP(6) NULL,
    CONSTRAINT chk_free_shipping_singleton CHECK (id = 1),
    CONSTRAINT chk_free_shipping_threshold CHECK (threshold IS NULL OR threshold > 0),
    CONSTRAINT chk_free_shipping_enabled CHECK (NOT enabled OR threshold IS NOT NULL)
);

INSERT INTO shop_free_shipping_policy (id) VALUES (1);

ALTER TABLE orders
    ADD COLUMN free_shipping_revision INT NULL,
    ADD COLUMN free_shipping_threshold DECIMAL(18,0) NULL,
    ADD COLUMN free_shipping_eligible_amount DECIMAL(18,2) NULL,
    ADD COLUMN free_shipping_quoted_fee DECIMAL(18,2) NULL;
