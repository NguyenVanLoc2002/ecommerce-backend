ALTER TABLE stored_assets
    ADD COLUMN poster_size_bytes INT NULL,
    ADD COLUMN next_poster_at DATETIME(6) NULL,
    ADD COLUMN poster_attempts INT NOT NULL DEFAULT 0,
    ADD INDEX idx_stored_asset_poster (purpose, state, next_poster_at);

UPDATE stored_assets
SET next_poster_at = UTC_TIMESTAMP(6)
WHERE purpose = 'REVIEW_VIDEO' AND state = 'AVAILABLE';
