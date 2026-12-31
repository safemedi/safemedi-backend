CREATE TABLE user_social_account (
    id BIGINT NOT NULL AUTO_INCREMENT,
    provider ENUM('APPLE', 'GOOGLE', 'KAKAO') NOT NULL,
    provider_subject VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    user_id BIGINT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_social_account_identity UNIQUE (provider, provider_subject),
    CONSTRAINT uk_social_account_user_provider UNIQUE (user_id, provider),
    CONSTRAINT fk_social_account_user FOREIGN KEY (user_id) REFERENCES `user` (id)
);

INSERT INTO user_social_account (provider, provider_subject, user_id)
SELECT social_provider, social_id, id
FROM `user`
WHERE social_provider IN ('APPLE', 'GOOGLE', 'KAKAO') AND social_id IS NOT NULL;

-- 기존 Kakao 로그인과 동일하게 KAKAO 행이 없을 때만 LEGACY 행에 연결한다.
INSERT INTO user_social_account (provider, provider_subject, user_id)
SELECT 'KAKAO', legacy.social_id, legacy.id
FROM `user` legacy
WHERE legacy.social_provider = 'LEGACY'
  AND legacy.social_id IS NOT NULL
  AND NOT EXISTS (
    SELECT 1
    FROM `user` kakao
    WHERE kakao.social_provider = 'KAKAO' AND kakao.social_id = legacy.social_id
  );
