-- Orders a customer places for themselves have no staff member behind them.
ALTER TABLE orders ALTER COLUMN created_by DROP NOT NULL;
ALTER TABLE accounting_period_transactions ALTER COLUMN recorded_by DROP NOT NULL;

-- Customers sign in with a code sent to their phone. These sessions are separate from staff
-- sign-in: they open only the /api/shop endpoints.
CREATE TABLE customer_sessions (
    id          UUID PRIMARY KEY,
    phone       VARCHAR(20) NOT NULL,
    token_hash  VARCHAR(64) NOT NULL UNIQUE,
    created_at  TIMESTAMP NOT NULL,
    expires_at  TIMESTAMP NOT NULL
);
