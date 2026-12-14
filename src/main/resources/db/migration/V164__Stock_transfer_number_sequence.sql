-- Transfer numbers come from a sequence: counting today's rows gave two instances the same number.
CREATE SEQUENCE stock_transfer_number_seq;

-- Start above every number already handed out.
SELECT setval('stock_transfer_number_seq',
              COALESCE(MAX(CAST(split_part(transfer_number, '-', 3) AS BIGINT)), 0) + 1, false)
FROM stock_transfers
WHERE transfer_number ~ '^ST-[0-9]{8}-[0-9]+$';
