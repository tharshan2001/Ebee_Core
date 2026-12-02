-- Marazin-style product fields: sub-category, alert quantity (low-stock threshold), shelf life,
-- weight, and "not for selling" (raw materials hidden from order pickers).

CREATE TABLE sub_categories (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    category_id UUID         NOT NULL REFERENCES categories(id) ON DELETE CASCADE,
    name        VARCHAR(100) NOT NULL,
    created_at  TIMESTAMP    NOT NULL DEFAULT NOW()
);
CREATE UNIQUE INDEX uq_sub_categories_name ON sub_categories (category_id, LOWER(name));

ALTER TABLE products ADD COLUMN sub_category    VARCHAR(100);
ALTER TABLE products ADD COLUMN alert_quantity  NUMERIC(14,3) CHECK (alert_quantity >= 0);
ALTER TABLE products ADD COLUMN shelf_life_days INTEGER CHECK (shelf_life_days > 0);
ALTER TABLE products ADD COLUMN weight          NUMERIC(10,3) CHECK (weight >= 0);
ALTER TABLE products ADD COLUMN not_for_selling BOOLEAN NOT NULL DEFAULT FALSE;
