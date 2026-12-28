-- How long a commission is held after delivery before it is ready to pay. It was fixed at 10 days.
ALTER TABLE commission_configs ADD COLUMN hold_days INTEGER NOT NULL DEFAULT 10
    CONSTRAINT chk_commission_hold_days CHECK (hold_days BETWEEN 0 AND 90);
