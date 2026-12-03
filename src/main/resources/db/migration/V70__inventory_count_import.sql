CREATE TABLE inventory_count_batches (
    id CHAR(36) NOT NULL PRIMARY KEY,
    owner_id CHAR(36) NOT NULL,
    preview_token CHAR(36) NOT NULL,
    upload_hash CHAR(64) NOT NULL,
    status VARCHAR(20) NOT NULL,
    staging LONGBLOB,
    result LONGBLOB,
    summary TEXT,
    updated_at DATETIME(6) NOT NULL,
    INDEX idx_inventory_count_queue (status, updated_at, id)
);

ALTER TABLE stock_movements ADD COLUMN source_row INT NULL;
