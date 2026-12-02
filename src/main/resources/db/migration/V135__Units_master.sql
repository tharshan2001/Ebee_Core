-- Units of measure as a master list (Marazin-style): short name and an optional "is a multiple of
-- another unit" relation (1 g = 0.001 kg). Each product is counted in one unit; existing products
-- are counted in Piece. Pack selling (product_units) is unchanged.

ALTER TABLE units ADD COLUMN short_name VARCHAR(20);
ALTER TABLE units ADD COLUMN base_unit_id UUID REFERENCES units(id);
ALTER TABLE units ADD COLUMN base_unit_multiplier NUMERIC(14,6) CHECK (base_unit_multiplier > 0);
ALTER TABLE units ADD CONSTRAINT chk_units_base_pair
    CHECK ((base_unit_id IS NULL) = (base_unit_multiplier IS NULL));

INSERT INTO units (name, short_name) VALUES ('Piece', 'pc'), ('Kilogram', 'kg'), ('Gram', 'g'), ('Litre', 'l')
ON CONFLICT (name) DO NOTHING;
UPDATE units SET short_name = LOWER(name) WHERE short_name IS NULL;
ALTER TABLE units ALTER COLUMN short_name SET NOT NULL;
UPDATE units g SET base_unit_id = k.id, base_unit_multiplier = 0.001
FROM units k WHERE g.name = 'Gram' AND k.name = 'Kilogram';

ALTER TABLE products ADD COLUMN unit_id UUID REFERENCES units(id);
UPDATE products SET unit_id = (SELECT id FROM units WHERE name = 'Piece');
CREATE INDEX idx_products_unit_id ON products(unit_id);
