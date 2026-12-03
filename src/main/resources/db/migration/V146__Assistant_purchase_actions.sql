-- Purchase orders prepared with Mr. Buzz, waiting for the same admin to approve or reject them.
CREATE TABLE assistant_purchase_actions (
    id                UUID PRIMARY KEY,
    requested_by      UUID           NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    supplier_id       UUID           NOT NULL REFERENCES suppliers (id) ON DELETE CASCADE,
    product_id        UUID           NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    quantity          NUMERIC(14, 3) NOT NULL,
    unit_price        NUMERIC(12, 2) NOT NULL,
    total             NUMERIC(16, 2) NOT NULL,
    status            VARCHAR(20)    NOT NULL,
    purchase_order_id UUID REFERENCES purchase_orders (id) ON DELETE SET NULL,
    expires_at        TIMESTAMP      NOT NULL,
    created_at        TIMESTAMP      NOT NULL,
    decided_at        TIMESTAMP
);

CREATE INDEX idx_assistant_purchase_actions_requester ON assistant_purchase_actions (requested_by, created_at);
