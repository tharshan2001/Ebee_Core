-- Stock adjustment documents: one reference number, location, date, type and reason for a set of
-- lines. Posting the lines moves stock (ADJUSTMENT, or DAMAGE for a loss) exactly as before; the
-- document is the record of why. Documents are never edited; a mistake is a new adjustment.

CREATE SEQUENCE stock_adjustment_seq START 1;

CREATE TABLE stock_adjustments (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    ref_no           VARCHAR(30)   NOT NULL UNIQUE,
    location_id      UUID          NOT NULL REFERENCES locations(id),
    adjustment_date  DATE          NOT NULL,
    adjustment_type  VARCHAR(10)   NOT NULL CHECK (adjustment_type IN ('NORMAL', 'ABNORMAL')),
    reason           TEXT          NOT NULL,
    amount_recovered NUMERIC(12,2) NOT NULL DEFAULT 0 CHECK (amount_recovered >= 0),
    created_by       UUID,
    created_at       TIMESTAMP     NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_stock_adjustments_date ON stock_adjustments (adjustment_date DESC);

CREATE TABLE stock_adjustment_lines (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    adjustment_id UUID          NOT NULL REFERENCES stock_adjustments(id) ON DELETE CASCADE,
    product_id    UUID          NOT NULL REFERENCES products(id),
    direction     VARCHAR(10)   NOT NULL CHECK (direction IN ('INCREASE', 'DECREASE')),
    quantity      NUMERIC(14,3) NOT NULL CHECK (quantity > 0),
    unit_cost     NUMERIC(14,4) NOT NULL DEFAULT 0,
    line_value    NUMERIC(14,2) NOT NULL DEFAULT 0,
    lot_number    VARCHAR(50),
    expiry_date   DATE
);
CREATE INDEX idx_stock_adjustment_lines_adjustment ON stock_adjustment_lines (adjustment_id);
