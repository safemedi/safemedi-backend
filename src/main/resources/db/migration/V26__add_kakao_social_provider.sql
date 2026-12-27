ALTER TABLE `user`
    MODIFY COLUMN `social_provider` ENUM('GOOGLE', 'KAKAO') NULL COMMENT '가입에 사용된 소셜 플랫폼';
