-- Online shop: delivery fees, vouchers, timed deals, banners, reviews, saved products and addresses.

-- A district with no row is delivered free, which is what happens today.
CREATE TABLE delivery_rates (
    district    VARCHAR(10) PRIMARY KEY,
    fee         NUMERIC(10, 2) NOT NULL DEFAULT 0 CHECK (fee >= 0),
    min_days    INTEGER CHECK (min_days >= 0),
    max_days    INTEGER CHECK (max_days >= 0)
);

CREATE TABLE vouchers (
    id             UUID PRIMARY KEY,
    code           VARCHAR(30) NOT NULL UNIQUE,
    discount_type  VARCHAR(10) NOT NULL CHECK (discount_type IN ('PERCENTAGE', 'FIXED')),
    discount_value NUMERIC(10, 2) NOT NULL CHECK (discount_value > 0),
    min_order      NUMERIC(12, 2),
    max_uses       INTEGER,
    starts_at      TIMESTAMP,
    ends_at        TIMESTAMP,
    active         BOOLEAN NOT NULL DEFAULT TRUE,
    created_at     TIMESTAMP NOT NULL DEFAULT now()
);

ALTER TABLE orders ADD COLUMN delivery_fee NUMERIC(12, 2) NOT NULL DEFAULT 0;
ALTER TABLE orders ADD COLUMN voucher_code VARCHAR(30);
ALTER TABLE orders ADD COLUMN voucher_discount NUMERIC(12, 2) NOT NULL DEFAULT 0;
CREATE INDEX idx_orders_voucher_code ON orders (voucher_code) WHERE voucher_code IS NOT NULL;

ALTER TABLE products ADD COLUMN discount_starts_at TIMESTAMP;
ALTER TABLE products ADD COLUMN discount_ends_at TIMESTAMP;

CREATE TABLE shop_banners (
    id          UUID PRIMARY KEY,
    title       VARCHAR(120) NOT NULL,
    image_url   VARCHAR(500),
    link        VARCHAR(255),
    sort_order  INTEGER NOT NULL DEFAULT 0,
    active      BOOLEAN NOT NULL DEFAULT TRUE,
    starts_at   TIMESTAMP,
    ends_at     TIMESTAMP
);

CREATE TABLE product_reviews (
    id          UUID PRIMARY KEY,
    product_id  UUID NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    customer_id UUID NOT NULL REFERENCES customers (id) ON DELETE CASCADE,
    rating      INTEGER NOT NULL CHECK (rating BETWEEN 1 AND 5),
    comment     VARCHAR(1000),
    hidden      BOOLEAN NOT NULL DEFAULT FALSE,
    created_at  TIMESTAMP NOT NULL DEFAULT now(),
    UNIQUE (product_id, customer_id)
);

CREATE TABLE shop_saved_products (
    id          UUID PRIMARY KEY,
    phone       VARCHAR(20) NOT NULL,
    product_id  UUID NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    created_at  TIMESTAMP NOT NULL DEFAULT now(),
    UNIQUE (phone, product_id)
);

CREATE TABLE shop_addresses (
    id          UUID PRIMARY KEY,
    phone       VARCHAR(20) NOT NULL,
    label       VARCHAR(40) NOT NULL,
    district    VARCHAR(10) NOT NULL,
    address     VARCHAR(255) NOT NULL,
    created_at  TIMESTAMP NOT NULL DEFAULT now()
);
CREATE INDEX idx_shop_addresses_phone ON shop_addresses (phone);
