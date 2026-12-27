ALTER TABLE `user`
    MODIFY COLUMN `social_provider` ENUM('GOOGLE', 'KAKAO', 'LEGACY', 'TEST') NULL COMMENT '가입에 사용된 소셜 플랫폼',
    MODIFY COLUMN `social_id` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NULL COMMENT '소셜 플랫폼 고유 식별값';

UPDATE `user`
SET social_provider = 'LEGACY'
WHERE social_provider IS NULL AND social_id IS NOT NULL;

ALTER TABLE `user`
    DROP INDEX `social_id`,
    ADD CONSTRAINT uk_user_social_identity UNIQUE (social_provider, social_id),
    ADD CONSTRAINT chk_user_social_identity CHECK (social_id IS NULL OR social_provider IS NOT NULL);

UPDATE `user`
SET social_id = SUBSTRING(social_id, 8)
WHERE social_provider = 'GOOGLE' AND social_id LIKE 'google:%';

ALTER TABLE refresh_token
    ADD INDEX idx_refresh_token_token_hash (token_hash),
    ADD INDEX idx_refresh_token_session_id (session_id);
