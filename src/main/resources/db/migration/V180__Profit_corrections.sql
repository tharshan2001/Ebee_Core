-- A closed month keeps its profit. When an order, commission or expense of a closed month is cancelled
-- or changed, one row puts the closed month back as it was and another books the change on the day it happens.
CREATE TABLE profit_corrections (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    booked_at    TIMESTAMP      NOT NULL,
    kind         VARCHAR(20)    NOT NULL,
    amount       NUMERIC(14, 2) NOT NULL,
    category     VARCHAR(40),
    order_id     UUID,
    reference_id UUID           NOT NULL,
    created_at   TIMESTAMP      NOT NULL DEFAULT now(),
    CONSTRAINT chk_profit_correction_kind CHECK (kind IN ('REVENUE', 'COST', 'COMMISSION', 'EXPENSE'))
);

CREATE INDEX idx_profit_corrections_kind_booked ON profit_corrections (kind, booked_at);
