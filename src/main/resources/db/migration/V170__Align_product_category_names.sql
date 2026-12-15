-- Category filters match the name exactly, so give products their category's own spelling.
UPDATE products p
SET category = c.name
FROM categories c
WHERE lower(p.category) = lower(c.name)
  AND p.category <> c.name
  AND (SELECT COUNT(*) FROM categories other WHERE lower(other.name) = lower(c.name)) = 1;
