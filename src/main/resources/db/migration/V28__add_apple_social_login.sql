ALTER TABLE `user`
    MODIFY COLUMN social_provider ENUM('GOOGLE', 'KAKAO', 'LEGACY', 'TEST', 'APPLE') NULL COMMENT '가입에 사용된 소셜 플랫폼',
    ADD COLUMN apple_refresh_token TEXT NULL COMMENT '암호화된 Apple refresh token';
