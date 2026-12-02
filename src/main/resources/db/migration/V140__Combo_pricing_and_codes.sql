-- Combos get an item code (shared numbering with products), an optional fixed selling price and
-- the profit margin it was set from. Without a selling price a combo still costs the sum of its
-- products' prices, as before.

ALTER TABLE combos ADD COLUMN item_code      VARCHAR(50);
ALTER TABLE combos ADD COLUMN selling_price  NUMERIC(10,2) CHECK (selling_price >= 0);
ALTER TABLE combos ADD COLUMN profit_percent NUMERIC(7,2);

UPDATE combos SET item_code = 'ITM-' || LPAD(nextval('item_code_seq')::text, 5, '0') WHERE item_code IS NULL;
CREATE UNIQUE INDEX uq_combos_item_code ON combos (LOWER(item_code));
