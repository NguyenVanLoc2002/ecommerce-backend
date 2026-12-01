ALTER TABLE addresses
    MODIFY district VARCHAR(100) NULL,
    ADD COLUMN province_code VARCHAR(2) NULL,
    ADD COLUMN ward_code VARCHAR(5) NULL,
    ADD CONSTRAINT chk_address_unit_pair CHECK (
        (province_code IS NULL AND ward_code IS NULL)
        OR (province_code IS NOT NULL AND ward_code IS NOT NULL AND district IS NULL)
    );

ALTER TABLE orders
    MODIFY shipping_district VARCHAR(100) NULL,
    ADD COLUMN shipping_province_code VARCHAR(2) NULL,
    ADD COLUMN shipping_ward_code VARCHAR(5) NULL;

ALTER TABLE invoices
    MODIFY billing_district VARCHAR(100) NULL,
    ADD COLUMN billing_province_code VARCHAR(2) NULL,
    ADD COLUMN billing_ward_code VARCHAR(5) NULL;
