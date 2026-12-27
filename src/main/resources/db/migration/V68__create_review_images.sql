CREATE TABLE review_images (
    id CHAR(36) PRIMARY KEY,
    customer_id CHAR(36) NOT NULL,
    order_item_id CHAR(36) NOT NULL,
    review_id CHAR(36) NULL,
    display_order INT NULL,
    content_type VARCHAR(30) NOT NULL,
    size_bytes INT NOT NULL,
    thumbnail_size_bytes INT NOT NULL,
    width INT NOT NULL,
    height INT NOT NULL,
    ready BOOLEAN NOT NULL DEFAULT FALSE,
    expires_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_review_image_customer FOREIGN KEY (customer_id) REFERENCES customers (id),
    CONSTRAINT fk_review_image_order_item FOREIGN KEY (order_item_id) REFERENCES order_items (id),
    CONSTRAINT fk_review_image_review FOREIGN KEY (review_id) REFERENCES reviews (id),
    CONSTRAINT uq_review_image_order UNIQUE (review_id, display_order),
    CONSTRAINT ck_review_image_attachment CHECK (
        (review_id IS NULL AND display_order IS NULL) OR
        (review_id IS NOT NULL AND display_order IS NOT NULL AND display_order >= 0 AND ready = TRUE)
    ),
    INDEX idx_review_image_expiry (review_id, expires_at),
    INDEX idx_review_image_staging (order_item_id, review_id, expires_at)
);
