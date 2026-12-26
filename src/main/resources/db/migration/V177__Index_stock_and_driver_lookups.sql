-- Stock history is read by inventory row, newest first, and it had only a product index.
CREATE INDEX IF NOT EXISTS idx_stock_inventory_created ON stock (inventory_id, created_at DESC);
-- A driver's open deliveries are counted on every delivery change.
CREATE INDEX IF NOT EXISTS idx_orders_delivery_assigned_to ON orders (delivery_assigned_to, delivery_status);
