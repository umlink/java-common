ALTER TABLE chat_session
    ADD COLUMN deleted_at DATETIME(3) NULL,
    DROP INDEX idx_chat_session_owner,
    ADD KEY idx_chat_session_owner (owner_id, deleted_at, updated_at, id);

ALTER TABLE chat_run
    ADD COLUMN prompt_tokens INT NULL,
    ADD COLUMN completion_tokens INT NULL;
