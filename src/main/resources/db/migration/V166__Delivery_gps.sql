-- Where to deliver, pinned by the customer or learnt at delivery, and where each delivery was handed over.
ALTER TABLE addresses ADD COLUMN latitude DOUBLE PRECISION;
ALTER TABLE addresses ADD COLUMN longitude DOUBLE PRECISION;

ALTER TABLE orders ADD COLUMN delivery_latitude DOUBLE PRECISION;
ALTER TABLE orders ADD COLUMN delivery_longitude DOUBLE PRECISION;
ALTER TABLE orders ADD COLUMN delivery_accuracy INTEGER;
ALTER TABLE orders ADD COLUMN delivered_latitude DOUBLE PRECISION;
ALTER TABLE orders ADD COLUMN delivered_longitude DOUBLE PRECISION;
ALTER TABLE orders ADD COLUMN delivered_accuracy INTEGER;
