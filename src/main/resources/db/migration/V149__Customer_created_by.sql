-- Who created the customer. An agent may see and edit the customers they created or have sold to.
ALTER TABLE customers ADD COLUMN IF NOT EXISTS created_by_user_id UUID REFERENCES users (id) ON DELETE SET NULL;
CREATE INDEX IF NOT EXISTS idx_customers_created_by_user ON customers (created_by_user_id);
