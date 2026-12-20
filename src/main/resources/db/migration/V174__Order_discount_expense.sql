-- A flat discount on a bill is an expense (category DISCOUNT) that points at its order.
ALTER TABLE expenses ADD COLUMN order_id UUID REFERENCES orders(id);
CREATE INDEX idx_expenses_order_id ON expenses(order_id);
