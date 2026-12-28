CREATE TABLE apple_token_revocation (
    user_id BIGINT NOT NULL,
    encrypted_token TEXT NULL,
    next_attempt_at DATETIME(6) NULL,
    completed_at DATETIME(6) NULL,
    PRIMARY KEY (user_id),
    INDEX idx_apple_revocation_due (next_attempt_at, user_id),
    CONSTRAINT fk_apple_revocation_user FOREIGN KEY (user_id) REFERENCES `user` (id),
    CONSTRAINT chk_apple_revocation_state CHECK (
        (encrypted_token IS NOT NULL AND next_attempt_at IS NOT NULL AND completed_at IS NULL) OR
        (encrypted_token IS NULL AND next_attempt_at IS NULL AND completed_at IS NOT NULL)
    )
);
