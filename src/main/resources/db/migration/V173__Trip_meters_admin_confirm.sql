-- Trip states: COMPLETED becomes DONE (terminal); ADMIN_COMPLETED is the new office-confirmed step before it.
UPDATE delivery_trips SET status = 'DONE' WHERE status = 'COMPLETED';

-- Odometer readings; mileage_km is end - start once both are known.
ALTER TABLE delivery_trips ADD COLUMN start_meter_km DECIMAL(10,1);
ALTER TABLE delivery_trips ADD COLUMN end_meter_km DECIMAL(10,1);

-- Petrol expenses record the litres bought.
ALTER TABLE expenses ADD COLUMN litres DECIMAL(8,2);
