CREATE TABLE chat_session_summary (
    session_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    version BIGINT NOT NULL,
    covered_question_seq BIGINT NOT NULL,
    body MEDIUMTEXT NOT NULL,
    provider VARCHAR(80) NOT NULL,
    updated_at DATETIME(3) NOT NULL,
    CONSTRAINT fk_summary_session FOREIGN KEY (session_id) REFERENCES chat_session(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE chat_compaction_job (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    session_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    automatic BOOLEAN NOT NULL,
    request_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_hash CHAR(64) CHARACTER SET ascii NOT NULL,
    model_id VARCHAR(64) CHARACTER SET ascii NOT NULL,
    model_version CHAR(64) CHARACTER SET ascii NOT NULL,
    provider VARCHAR(80) NOT NULL,
    base_version BIGINT NOT NULL,
    target_seq BIGINT NOT NULL,
    status VARCHAR(16) CHARACTER SET ascii NOT NULL,
    reason VARCHAR(48) CHARACTER SET ascii NULL,
    saved_units INT NULL,
    prompt_tokens INT NULL,
    completion_tokens INT NULL,
    total_tokens INT NULL,
    created_at DATETIME(3) NOT NULL,
    deadline_at DATETIME(3) NOT NULL,
    finished_at DATETIME(3) NULL,
    UNIQUE KEY uk_compaction_request (session_id, automatic, request_key),
    KEY idx_compaction_active (session_id, status, deadline_at),
    KEY idx_compaction_target (session_id, base_version, target_seq),
    CONSTRAINT fk_compaction_session FOREIGN KEY (session_id) REFERENCES chat_session(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
