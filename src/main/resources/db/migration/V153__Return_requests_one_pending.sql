-- V121 allowed only one non-rejected return request per order for good, so after one approved
-- return the customer could never return anything else from the same order. The real rule is
-- one request waiting for review at a time; approved ones are history (returnable quantity on
-- the order items caps what can still be returned).
DROP INDEX IF EXISTS idx_return_exchange_active;
CREATE UNIQUE INDEX idx_return_exchange_pending
    ON return_exchange_requests(order_id)
    WHERE status = 'PENDING_REVIEW';
