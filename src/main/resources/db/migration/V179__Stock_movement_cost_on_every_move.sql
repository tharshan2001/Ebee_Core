-- Every stock movement now records what the units cost, so stock can be valued on any past date.
-- Five decimals: quantity (3) x unit cost (2), so adding the movements up never drifts from the batches.
-- Movements from before this migration stay NULL and are estimated at the product's average cost.
ALTER TABLE stock ALTER COLUMN cost_value TYPE NUMERIC(19,5);
CREATE INDEX IF NOT EXISTS idx_stock_created_at ON stock(created_at);
