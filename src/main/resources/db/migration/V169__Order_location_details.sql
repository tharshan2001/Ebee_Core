-- The order keeps who took its delivery point and when, along with the point itself.
ALTER TABLE orders ADD COLUMN delivery_location_source VARCHAR(10);
ALTER TABLE orders ADD COLUMN delivery_located_at TIMESTAMP;
