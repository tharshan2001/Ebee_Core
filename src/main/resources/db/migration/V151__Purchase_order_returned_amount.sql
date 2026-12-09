-- What has gone back to the supplier on each purchase order (net cost plus input VAT), so the
-- order can show total, returned, paid and owed without them contradicting each other.
ALTER TABLE purchase_orders ADD COLUMN IF NOT EXISTS returned_amount NUMERIC(12,2) NOT NULL DEFAULT 0;

UPDATE purchase_orders po
SET returned_amount = COALESCE((
    SELECT SUM(i.returned_quantity * (i.unit_price + i.unit_tax))
    FROM purchase_order_items i
    WHERE i.purchase_order_id = po.id AND i.returned_quantity > 0
), 0)
WHERE EXISTS (
    SELECT 1 FROM purchase_order_items i
    WHERE i.purchase_order_id = po.id AND i.returned_quantity > 0
);
