CREATE TABLE demo_inventory (
    sku VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    available INT NOT NULL,
    CONSTRAINT ck_inventory_available CHECK (available >= 0)
) ENGINE=InnoDB;

CREATE TABLE demo_order (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    owner_issuer VARCHAR(320) NOT NULL,
    owner_subject VARCHAR(255) NOT NULL,
    creation_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    sku VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    quantity INT NOT NULL,
    status VARCHAR(16) NOT NULL,
    UNIQUE KEY uk_order_creation (owner_issuer, owner_subject, creation_key),
    CONSTRAINT ck_order_quantity CHECK (quantity > 0),
    CONSTRAINT ck_order_status CHECK (status IN ('PLACED', 'CANCELLED', 'COMPLETED'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
