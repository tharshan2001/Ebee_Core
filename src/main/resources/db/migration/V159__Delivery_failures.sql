-- Every failed delivery attempt, kept after the order is retried, reassigned or cancelled.
CREATE TABLE delivery_failures (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id       UUID NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    driver_user_id UUID REFERENCES users(id) ON DELETE SET NULL,
    reason         TEXT,
    failed_at      TIMESTAMP NOT NULL
);
CREATE INDEX idx_delivery_failures_order ON delivery_failures(order_id);
CREATE INDEX idx_delivery_failures_failed_at ON delivery_failures(failed_at);
CREATE INDEX idx_delivery_failures_driver ON delivery_failures(driver_user_id);

ALTER TABLE orders ADD COLUMN failed_delivery_attempts INTEGER NOT NULL DEFAULT 0;

-- Only orders still showing a failure can be recovered; attempts already reset are lost.
INSERT INTO delivery_failures (order_id, driver_user_id, reason, failed_at)
SELECT id, delivery_assigned_to, delivery_failure_reason, COALESCE(updated_at, created_at)
FROM orders WHERE delivery_status IN ('FAILED', 'FAILED_PERMANENT');

UPDATE orders SET failed_delivery_attempts = 1 WHERE delivery_status IN ('FAILED', 'FAILED_PERMANENT');
