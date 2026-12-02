-- Variations: a VARIABLE product is a header (name, category, brand, ...) with no stock of its own.
-- Each variation is an ordinary product row pointing at the header, so stock, orders, purchases,
-- transfers and costing work on variations without any other change.

ALTER TABLE products ADD COLUMN product_type VARCHAR(10) NOT NULL DEFAULT 'SINGLE'
    CHECK (product_type IN ('SINGLE', 'VARIABLE'));
ALTER TABLE products ADD COLUMN parent_product_id UUID REFERENCES products(id);
ALTER TABLE products ADD COLUMN variation_name VARCHAR(100);
ALTER TABLE products ADD CONSTRAINT chk_products_variation_pair
    CHECK ((parent_product_id IS NULL) = (variation_name IS NULL));
ALTER TABLE products ADD CONSTRAINT chk_products_header_has_no_parent
    CHECK (product_type = 'SINGLE' OR parent_product_id IS NULL);
CREATE INDEX idx_products_parent ON products(parent_product_id);

-- Reusable sets of variation values (Size: S, M, L).
CREATE TABLE variation_templates (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name       VARCHAR(50) NOT NULL UNIQUE,
    created_at TIMESTAMP   NOT NULL DEFAULT NOW()
);
CREATE TABLE variation_template_values (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    template_id UUID        NOT NULL REFERENCES variation_templates(id) ON DELETE CASCADE,
    value       VARCHAR(50) NOT NULL,
    sort_order  INTEGER     NOT NULL DEFAULT 0,
    UNIQUE (template_id, value)
);
