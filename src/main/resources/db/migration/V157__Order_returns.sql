-- Each item return is recorded on the day it happens, so the sales and profit reports can show it in
-- that month instead of rewriting the month the order was sold in. Returns before this table existed
-- keep their old behaviour (they are already folded into the order's total).
CREATE TABLE order_returns (
    id          UUID PRIMARY KEY,
    order_id    UUID NOT NULL REFERENCES orders(id),
    net_amount  NUMERIC(14,2) NOT NULL,
    cost_amount NUMERIC(14,2) NOT NULL DEFAULT 0,
    created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_order_returns_order ON order_returns(order_id);
CREATE INDEX idx_order_returns_created ON order_returns(created_at);
