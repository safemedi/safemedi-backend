-- 세션 식별자가 없는 기존 토큰은 이행 시 폐기한다. 배포 후 재로그인이 필요하다.
DELETE FROM refresh_token;
ALTER TABLE refresh_token
    CHANGE COLUMN token token_hash varchar(64) NOT NULL COMMENT 'SHA-256 refresh token hash',
    ADD COLUMN session_id varchar(36) NOT NULL,
    ADD COLUMN access_token_id varchar(36) NULL,
    ADD COLUMN revoked bit NOT NULL DEFAULT 0,
    ADD UNIQUE KEY uk_refresh_token_access_id (access_token_id);

CREATE TABLE used_refresh_token (
    token_hash varchar(64) PRIMARY KEY,
    session_id varchar(36) NOT NULL,
    expires_at datetime(6) NOT NULL,
    KEY idx_used_refresh_token_expires_at (expires_at)
);
