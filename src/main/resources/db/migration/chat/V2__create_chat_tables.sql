CREATE TABLE chat_session (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    owner_id CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    title VARCHAR(120) NOT NULL,
    created_at DATETIME(3) NOT NULL,
    updated_at DATETIME(3) NOT NULL,
    active_run_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    next_message_seq BIGINT NOT NULL DEFAULT 1,
    KEY idx_chat_session_owner (owner_id, updated_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE chat_message (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    session_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    message_seq BIGINT NOT NULL,
    `role` VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    body MEDIUMTEXT NOT NULL,
    created_at DATETIME(3) NOT NULL,
    UNIQUE KEY uk_chat_message_seq (session_id, message_seq),
    CONSTRAINT fk_chat_message_session FOREIGN KEY (session_id) REFERENCES chat_session(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE chat_run (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    session_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_message_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    assistant_message_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    client_request_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    owner_instance_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    pending_deadline_at DATETIME(3) NOT NULL,
    lease_until DATETIME(3) NULL,
    deadline_at DATETIME(3) NULL,
    snapshot_seq BIGINT NOT NULL DEFAULT 0,
    delivery_mode VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    error_code VARCHAR(48) CHARACTER SET ascii COLLATE ascii_bin NULL,
    token_usage INT NULL,
    provider_request_id VARCHAR(200) NULL,
    created_at DATETIME(3) NOT NULL,
    started_at DATETIME(3) NULL,
    finished_at DATETIME(3) NULL,
    UNIQUE KEY uk_chat_run_request (session_id, client_request_id),
    UNIQUE KEY uk_chat_run_assistant (assistant_message_id),
    KEY idx_chat_run_pending (status, pending_deadline_at, id),
    KEY idx_chat_run_lease (status, lease_until, id),
    KEY idx_chat_run_user (user_message_id, status, id),
    CONSTRAINT fk_chat_run_session FOREIGN KEY (session_id) REFERENCES chat_session(id),
    CONSTRAINT fk_chat_run_user FOREIGN KEY (user_message_id) REFERENCES chat_message(id),
    CONSTRAINT fk_chat_run_assistant FOREIGN KEY (assistant_message_id) REFERENCES chat_message(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
