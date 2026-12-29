CREATE TABLE purchase_order (
    order_no CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    owner_issuer VARCHAR(320) NOT NULL,
    owner_subject VARCHAR(255) NOT NULL,
    creation_key CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    supplier VARCHAR(100) NOT NULL,
    status VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    remark VARCHAR(255),
    created_at DATETIME(3) NOT NULL,
    finished_at DATETIME(3),
    UNIQUE KEY uk_purchase_intent (owner_issuer, owner_subject, creation_key),
    KEY ix_purchase_owner (owner_issuer, owner_subject, created_at DESC, order_no DESC),
    CHECK ((status = 'PENDING' AND finished_at IS NULL)
        OR (status IN ('RECEIVED', 'CANCELLED') AND finished_at IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;

CREATE TABLE purchase_order_item (
    order_no CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    sku VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name VARCHAR(100) NOT NULL,
    unit_price_cents INT NOT NULL CHECK (unit_price_cents > 0),
    quantity INT NOT NULL CHECK (quantity > 0),
    confirmed_version BIGINT NOT NULL CHECK (confirmed_version > 0),
    PRIMARY KEY (order_no, sku),
    KEY ix_purchase_sku (sku, order_no),
    FOREIGN KEY (order_no) REFERENCES purchase_order(order_no)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
