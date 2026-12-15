-- A banner can open a hand-picked list of products.
CREATE TABLE shop_banner_products (
    banner_id  UUID NOT NULL REFERENCES shop_banners (id) ON DELETE CASCADE,
    product_id UUID NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    PRIMARY KEY (banner_id, product_id)
);
