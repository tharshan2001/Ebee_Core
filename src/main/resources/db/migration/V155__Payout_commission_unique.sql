-- A commission may be on only one payout statement. Skipped (with a notice) if duplicates from
-- the old double-batch bug already exist, so the migration can never block start-up; clean those up
-- and add the index by hand.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM payout_commission_ids GROUP BY commission_id HAVING COUNT(*) > 1) THEN
        RAISE NOTICE 'payout_commission_ids has duplicate commission ids; unique index not created';
    ELSE
        CREATE UNIQUE INDEX IF NOT EXISTS uq_payout_commission_ids_commission
            ON payout_commission_ids (commission_id);
    END IF;
END $$;
