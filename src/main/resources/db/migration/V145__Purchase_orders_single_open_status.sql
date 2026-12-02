-- Purchase orders no longer go through Draft / Pending / Approved: an open order is simply Ordered.
UPDATE purchase_orders SET status = 'ORDERED' WHERE status IN ('DRAFT', 'PENDING', 'APPROVED');
ALTER TABLE purchase_orders ALTER COLUMN status SET DEFAULT 'ORDERED';
