-- A finished or cancelled trip no longer holds on to its name, so a regular route can reuse it.
ALTER TABLE delivery_trips DROP CONSTRAINT IF EXISTS delivery_trips_name_key;

CREATE UNIQUE INDEX uq_delivery_trips_open_name ON delivery_trips (name)
    WHERE status IN ('PLANNED', 'IN_PROGRESS');
