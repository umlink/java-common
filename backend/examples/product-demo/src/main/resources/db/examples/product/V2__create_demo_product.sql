CREATE TABLE demo_product (
    owner_issuer VARCHAR(320) NOT NULL,
    owner_subject VARCHAR(255) NOT NULL,
    sku VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name VARCHAR(100) NOT NULL,
    price_cents INT NOT NULL,
    PRIMARY KEY (owner_issuer, owner_subject, sku),
    CONSTRAINT ck_demo_product_price CHECK (price_cents >= 0)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
