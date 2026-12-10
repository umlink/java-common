CREATE TABLE agent (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    creator_issuer VARCHAR(320) NOT NULL,
    creator_subject VARCHAR(255) NOT NULL,
    creation_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    creation_name VARCHAR(120) NOT NULL,
    display_name VARCHAR(120) NOT NULL,
    UNIQUE KEY uk_agent_creation (creator_issuer, creator_subject, creation_key)
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
