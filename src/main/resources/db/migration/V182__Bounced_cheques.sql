-- A cheque the bank sent back: the payment stays on the order, marked with the day it came back, and no longer counts.
ALTER TABLE payments ADD COLUMN bounced_on DATE;
