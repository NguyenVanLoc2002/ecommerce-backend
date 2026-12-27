-- Let the Admin exact-name branch seek directly without scanning the catalog.
CREATE INDEX idx_products_name ON products (name);
