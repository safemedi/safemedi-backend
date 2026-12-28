ALTER TABLE apple_token_revocation
    DROP CHECK chk_apple_revocation_state,
    ADD CONSTRAINT chk_apple_revocation_recovery_state CHECK (
        (encrypted_token IS NOT NULL AND completed_at IS NULL) OR
        (encrypted_token IS NULL AND next_attempt_at IS NULL AND completed_at IS NOT NULL)
    );
