-- MEENA@... and meena@... are one address. Accounts that differ only in capitals are left as they are:
-- someone has to decide which one stays.
UPDATE users u SET email = LOWER(TRIM(u.email))
WHERE u.email <> LOWER(TRIM(u.email))
  AND NOT EXISTS (SELECT 1 FROM users o WHERE o.id <> u.id AND LOWER(TRIM(o.email)) = LOWER(TRIM(u.email)));

CREATE INDEX idx_users_email_lower ON users (LOWER(email));
