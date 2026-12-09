-- The batches a transfer line took from the source, so the destination receives them with the same
-- lot number, dates and unit cost instead of one anonymous batch. Empty for transfers dispatched
-- before this migration (they keep arriving as a single batch at the average cost).
CREATE TABLE stock_transfer_item_lots (
    item_id           UUID          NOT NULL REFERENCES stock_transfer_items(id) ON DELETE CASCADE,
    lot_number        VARCHAR(50),
    expiry_date       DATE,
    manufactured_date DATE,
    quantity          NUMERIC(14,3) NOT NULL CHECK (quantity > 0),
    unit_cost         NUMERIC(14,4) NOT NULL
);
CREATE INDEX idx_stock_transfer_item_lots_item ON stock_transfer_item_lots (item_id);
