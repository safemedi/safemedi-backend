DELETE account
FROM user_social_account account
JOIN `user` owner ON owner.id = account.user_id
WHERE account.provider = 'GOOGLE' AND owner.deleted_at IS NOT NULL;

-- Google로 다시 가입할 때 기존 회원 테이블의 유니크 키와 충돌하지 않도록 한다.
UPDATE `user`
SET social_id = NULL
WHERE social_provider = 'GOOGLE' AND deleted_at IS NOT NULL AND social_id IS NOT NULL;
