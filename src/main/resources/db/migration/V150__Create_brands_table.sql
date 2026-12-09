-- Brands, managed like categories. Products keep the brand by name.
CREATE TABLE brands (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name VARCHAR(100) NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE UNIQUE INDEX uq_brands_name_lower ON brands (lower(name));

-- One brand per distinct name already on products (case-insensitive), using the most common spelling.
INSERT INTO brands (id, name)
SELECT DISTINCT ON (key) gen_random_uuid(), name
FROM (
    SELECT trim(brand) AS name, lower(trim(brand)) AS key, COUNT(*) AS uses
    FROM products
    WHERE brand IS NOT NULL AND trim(brand) <> ''
    GROUP BY trim(brand)
) spellings
ORDER BY key, uses DESC, name;

-- Line products up with the canonical spelling.
UPDATE products p
SET brand = b.name
FROM brands b
WHERE p.brand IS NOT NULL AND lower(trim(p.brand)) = lower(b.name) AND p.brand <> b.name;
