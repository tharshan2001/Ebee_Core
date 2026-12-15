-- How far a saved point can be trusted: how close the reading was, who took it, and when.
ALTER TABLE addresses ADD COLUMN location_accuracy INTEGER;
ALTER TABLE addresses ADD COLUMN location_source VARCHAR(10);
ALTER TABLE addresses ADD COLUMN located_at TIMESTAMP;
