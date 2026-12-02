-- Measurement units next to Piece, Kilogram, Gram and Litre: length and a few more weight and
-- volume units, each tied to its base unit (1 cm = 0.01 m). Units that already exist are kept.

INSERT INTO units (name, short_name) VALUES ('Metre', 'm'), ('Tonne', 't'), ('Millilitre', 'ml')
ON CONFLICT (name) DO NOTHING;

INSERT INTO units (name, short_name) VALUES ('Centimetre', 'cm'), ('Millimetre', 'mm')
ON CONFLICT (name) DO NOTHING;

UPDATE units u SET base_unit_id = b.id, base_unit_multiplier = v.multiplier
FROM (VALUES ('Centimetre', 'Metre', 0.01), ('Millimetre', 'Metre', 0.001),
             ('Tonne', 'Kilogram', 1000), ('Millilitre', 'Litre', 0.001)) AS v(name, base, multiplier)
JOIN units b ON b.name = v.base
WHERE u.name = v.name AND u.base_unit_id IS NULL;
