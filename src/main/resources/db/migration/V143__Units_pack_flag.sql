-- Pack names (Box, Dozen...) are sold by the pack; measurement units (kg, m...) are what stock is
-- counted in. The flag lets the product form offer only the measurement units.

ALTER TABLE units ADD COLUMN is_pack BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE units SET is_pack = TRUE WHERE name IN ('Box', 'Pack', 'Dozen', 'Carton', 'Bundle');
