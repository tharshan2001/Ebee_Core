-- Cost of stock written off as expired, so it can be charged to profit and loss. Only expiry
-- write-offs fill it; earlier ones (before this migration) stay NULL and count as zero.
ALTER TABLE stock ADD COLUMN cost_value NUMERIC(14,2);
