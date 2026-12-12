CREATE TABLE chat_model (
    id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    display_name VARCHAR(80) NOT NULL,
    images BOOLEAN NOT NULL,
    text_files BOOLEAN NOT NULL,
    efforts VARCHAR(100) NOT NULL,
    enabled BOOLEAN NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE chat_attachment (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    owner_id CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    session_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    object_key VARCHAR(200) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
    file_name VARCHAR(160) NOT NULL,
    mime_type VARCHAR(48) NOT NULL,
    byte_size INT NOT NULL,
    state VARCHAR(12) NOT NULL,
    expires_at DATETIME(3) NULL,
    KEY idx_chat_attachment_expiry (expires_at, id),
    CONSTRAINT fk_attachment_session FOREIGN KEY (session_id) REFERENCES chat_session(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

ALTER TABLE chat_message ADD attachment_ids VARCHAR(147) CHARACTER SET ascii NULL;
ALTER TABLE chat_run
    ADD model_id VARCHAR(64) CHARACTER SET ascii NULL,
    ADD model_name VARCHAR(80) NULL,
    ADD provider VARCHAR(80) NULL,
    ADD model_version CHAR(64) CHARACTER SET ascii NULL,
    ADD effort VARCHAR(16) CHARACTER SET ascii NULL;
