-- Quantities become decimals (up to 3 places) so a product counted in kg or litres can be sold by
-- 2.5. Whole-number products keep whole numbers: existing values convert exactly. Pack sizes
-- (units_per_pack, units_per_sales_unit) stay whole numbers.

ALTER TABLE inventory           ALTER COLUMN quantity          TYPE NUMERIC(14,3),
                                ALTER COLUMN reserved_quantity TYPE NUMERIC(14,3),
                                ALTER COLUMN reorder_level     TYPE NUMERIC(14,3);
ALTER TABLE inventory_layers    ALTER COLUMN quantity           TYPE NUMERIC(14,3),
                                ALTER COLUMN remaining_quantity TYPE NUMERIC(14,3);
ALTER TABLE stock               ALTER COLUMN quantity_change          TYPE NUMERIC(14,3),
                                ALTER COLUMN quantity_before          TYPE NUMERIC(14,3),
                                ALTER COLUMN quantity_after           TYPE NUMERIC(14,3),
                                ALTER COLUMN reserved_quantity_before TYPE NUMERIC(14,3),
                                ALTER COLUMN reserved_quantity_after  TYPE NUMERIC(14,3);
ALTER TABLE order_items         ALTER COLUMN quantity          TYPE NUMERIC(14,3),
                                ALTER COLUMN returned_quantity TYPE NUMERIC(14,3);
ALTER TABLE order_item_lots     ALTER COLUMN quantity          TYPE NUMERIC(14,3),
                                ALTER COLUMN returned_quantity TYPE NUMERIC(14,3);
ALTER TABLE purchase_order_items ALTER COLUMN quantity          TYPE NUMERIC(14,3),
                                 ALTER COLUMN received_quantity TYPE NUMERIC(14,3),
                                 ALTER COLUMN returned_quantity TYPE NUMERIC(14,3);
ALTER TABLE return_request_items ALTER COLUMN quantity TYPE NUMERIC(14,3);
ALTER TABLE stock_transfer_items ALTER COLUMN quantity TYPE NUMERIC(14,3);
ALTER TABLE combo_items          ALTER COLUMN quantity TYPE NUMERIC(14,3);
