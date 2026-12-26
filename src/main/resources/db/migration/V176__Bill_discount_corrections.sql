-- The part of paid_amount that is a bill discount, not money: never refunded, never "collected".
ALTER TABLE orders ADD COLUMN bill_discount NUMERIC(12, 2) NOT NULL DEFAULT 0;

-- An order returned or cancelled before this kept only what is still in paid_amount.
UPDATE orders o
SET bill_discount = LEAST(d.total, o.paid_amount)
FROM (SELECT order_id, SUM(amount) AS total FROM payments WHERE payment_method = 'DISCOUNT' GROUP BY order_id) d
WHERE d.order_id = o.id;

-- Taking a discount back (undone, or its goods returned) is a negative DISCOUNT expense dated the day
-- it happens and pointing at the discount, so a closed month never changes.
ALTER TABLE expenses ADD COLUMN corrects_id UUID REFERENCES expenses(id);
CREATE INDEX idx_expenses_corrects_id ON expenses(corrects_id);
ALTER TABLE expenses DROP CONSTRAINT chk_expenses_amount_positive;
ALTER TABLE expenses ADD CONSTRAINT chk_expenses_amount_positive
    CHECK (amount > 0 OR (corrects_id IS NOT NULL AND amount < 0));
