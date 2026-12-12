ALTER TABLE chat_run
    ADD COLUMN continued_from CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD UNIQUE KEY uk_chat_run_continued_from (continued_from);
