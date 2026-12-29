CREATE TABLE inventory_item (
    sku VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    category VARCHAR(40) NOT NULL,
    supplier VARCHAR(100) NOT NULL,
    unit_price_cents INT NOT NULL CHECK (unit_price_cents > 0),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    on_hand INT NOT NULL CHECK (on_hand >= 0),
    in_transit INT NOT NULL DEFAULT 0 CHECK (in_transit >= 0),
    safety_qty INT NOT NULL CHECK (safety_qty > 0),
    target_qty INT NOT NULL,
    version BIGINT NOT NULL DEFAULT 1 CHECK (version > 0),
    CHECK (target_qty >= safety_qty),
    CHECK (on_hand + in_transit <= 2147483647)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

CREATE TABLE inventory_record (
    order_no CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    sku VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    action VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    quantity INT NOT NULL CHECK (quantity > 0),
    occurred_at DATETIME(3) NOT NULL,
    PRIMARY KEY (order_no, sku, action),
    KEY ix_item_time (sku, occurred_at),
    FOREIGN KEY (sku) REFERENCES inventory_item(sku),
    CHECK (action IN ('ORDERED', 'CANCELLED', 'RECEIVED'))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
