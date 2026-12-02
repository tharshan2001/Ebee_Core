-- Production: a recipe says how a finished product is made (ingredients per batch, wastage,
-- labour and overhead); a production run takes the ingredients out of stock and adds the finished
-- goods as one batch at its real cost. Runs are records and are never edited.

CREATE SEQUENCE production_seq START 1;

CREATE TABLE recipes (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    finished_product_id UUID          NOT NULL UNIQUE REFERENCES products(id),
    output_quantity     NUMERIC(14,3) NOT NULL CHECK (output_quantity > 0),
    extra_cost          NUMERIC(12,2) NOT NULL DEFAULT 0 CHECK (extra_cost >= 0),
    notes               TEXT,
    is_active           BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMP     NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMP     NOT NULL DEFAULT NOW()
);

CREATE TABLE recipe_ingredients (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    recipe_id        UUID          NOT NULL REFERENCES recipes(id) ON DELETE CASCADE,
    product_id       UUID          NOT NULL REFERENCES products(id),
    quantity         NUMERIC(14,3) NOT NULL CHECK (quantity > 0),
    wastage_percent  NUMERIC(5,2)  NOT NULL DEFAULT 0 CHECK (wastage_percent >= 0 AND wastage_percent < 100),
    UNIQUE (recipe_id, product_id)
);

CREATE TABLE production_runs (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    ref_no              VARCHAR(30)   NOT NULL UNIQUE,
    recipe_id           UUID          NOT NULL REFERENCES recipes(id),
    finished_product_id UUID          NOT NULL REFERENCES products(id),
    location_id         UUID          NOT NULL REFERENCES locations(id),
    run_date            DATE          NOT NULL,
    batches             NUMERIC(10,3) NOT NULL CHECK (batches > 0),
    planned_quantity    NUMERIC(14,3) NOT NULL,
    quantity_made       NUMERIC(14,3) NOT NULL CHECK (quantity_made > 0),
    quantity_lost       NUMERIC(14,3) NOT NULL DEFAULT 0,
    ingredient_cost     NUMERIC(14,2) NOT NULL,
    labour_cost         NUMERIC(14,2) NOT NULL DEFAULT 0,
    extra_cost          NUMERIC(14,2) NOT NULL DEFAULT 0,
    total_cost          NUMERIC(14,2) NOT NULL,
    unit_cost           NUMERIC(14,4) NOT NULL,
    lot_number          VARCHAR(50),
    expiry_date         DATE,
    notes               TEXT,
    created_by          UUID,
    created_at          TIMESTAMP     NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_production_runs_date ON production_runs (run_date DESC);

CREATE TABLE production_run_ingredients (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    run_id        UUID          NOT NULL REFERENCES production_runs(id) ON DELETE CASCADE,
    product_id    UUID          NOT NULL REFERENCES products(id),
    quantity_used NUMERIC(14,3) NOT NULL,
    cost          NUMERIC(14,2) NOT NULL
);
CREATE INDEX idx_production_run_ingredients_run ON production_run_ingredients (run_id);
