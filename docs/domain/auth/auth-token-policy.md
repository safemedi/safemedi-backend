# 인증 토큰 정책 (SAF-227)

- 액세스 토큰은 15분, 리프레쉬 토큰은 14일 동안 유효하다. 회전 시점부터 각각 다시 계산하며, 별도의 최대 로그인 유지기간은 두지 않는다.
- 기존과 같이 사용자당 활성 세션은 하나다. 새 로그인은 기존 세션의 액세스·리프레쉬를 무효화한다.
- 모든 JWT에 무작위 UUID `jti`를 부여한다. 서명 키와 `tokenType`으로 액세스와 리프레쉬를 구분한다.
- 신규 JWT는 `sub`에 내부 `user.id`를 저장하고 `subjectType=userId`를 포함한다. 소셜 로그인은 `user_social_account`의 `(provider, provider_subject)`로 계정을 찾는다.
- V27 이전 JWT는 토큰에 적힌 소셜 ID와 별개로 저장된 세션의 사용자 ID를 사용한다. 액세스는 `jti`, 리프레쉬는 토큰 해시와 사용 이력의 세션 ID로 확인하며, 재발급하면 새 형식의 JWT로 전환된다.
- `refresh_token.token_hash`에는 SHA-256 해시만 저장한다. 원문은 발급 응답으로만 전달한다.
- 로그인·갱신·로그아웃·탈퇴는 사용자 행을 먼저 잠근다. 갱신은 READ_COMMITTED 트랜잭션에서 저장된 토큰을 잠금 조회하여 검증·사용 이력 저장·교체를 수행한다.
- 첫 로그인은 READ_COMMITTED에서 공급자 복합 유일키로 계정을 생성하고 같은 키의 동시 요청은 생성된 행을 잠근다. 기존 사용자의 계정 정보와 최초 가입 시각은 유지한다.
- 사용한 리프레쉬의 해시와 세션 ID는 원래 토큰 만료 시각까지 `used_refresh_token`에 남긴다. 만료 이력은 시간당 정리한다.
- 같은 세션에서 사용한 토큰을 재사용하면 세션을 폐기하고 `INVALID_REFRESH_TOKEN`을 반환한다. 이 오류에 대해서만 폐기 트랜잭션을 커밋한다. 이전 로그인 세션의 토큰으로 새 로그인 세션을 폐기하지 않는다.
- 인증 필터는 JWT 만료·서명·종류, 블랙리스트, 현재 세션의 액세스 `jti`를 확인한다. 회전 직후 기존 액세스는 이후 인증 검사에서 거절한다. 이미 인증 검사를 통과해 실행 중인 요청까지 취소하지는 않는다.
- 로그아웃·탈퇴는 현재 세션을 삭제하여 해당 사용자의 모든 기존 토큰을 무효화한다.

## 클라이언트 연동

토큰 재발급은 `POST /api/v1/auth/reissue`를 사용한다. 갱신 성공 시 응답의 액세스와 리프레쉬 토큰을 함께 교체해야 한다.

동시 갱신은 첫 요청만 성공하며, 두 번째 요청이 재사용으로 탐지되면 첫 응답의 토큰까지 폐기된다. 클라이언트는 갱신 요청 하나의 결과를 다른 요청이 공유하도록 구현해야 한다. 네트워크 타임아웃으로 갱신 응답을 받지 못한 경우에도 같은 리프레쉬로 자동 재시도하지 않고 재로그인한다. 유예기간이나 재시도용 멱등 응답은 지원하지 않는다.

### 소셜 계정 연결

`GET /api/v1/auth/connections`로 현재 사용자의 연결 목록을 조회한다. 기존에 연결된 공급자 중 하나로 다시 인증한 다음 추가할 계정도 인증한다. 두 요청 모두 현재 세션의 액세스 토큰이 필요하다.

```http
POST /api/v1/auth/connections/google
Authorization: Bearer <SafeMedi 액세스 토큰>
Content-Type: application/json

{
  "existingProvider": "kakao",
  "existingAccount": { "accessToken": "<기존 Kakao 계정 인증 결과>" },
  "targetAccount": { "idToken": "<추가할 Google 계정 인증 결과>" }
}
```

두 인증 객체의 필드는 각 공급자의 로그인 요청과 같다. 기존 계정 인증에는 SafeMedi 로그인 API를 호출하지 않고 공급자 인증 결과를 사용한다. Apple 승인 코드는 한 번만 사용할 수 있으므로 실패하면 새로 인증한다. 기존 계정 소유자가 다르면 403(`AUTH_009`), 대상 계정이 다른 사용자에게 연결됐거나 같은 공급자의 다른 계정이 이미 연결됐으면 409(`AUTH_007`, `AUTH_008`)를 반환한다.

### iOS Apple 로그인

로그인마다 iOS 앱에서 예측 불가능한 nonce를 새로 만들고, SHA-256 해시를 소문자 16진수로 변환해 `ASAuthorizationAppleIDRequest.nonce`에 넣는다. Apple 응답을 받은 뒤 원본 nonce(32~256자)와 UTF-8로 변환한 `authorizationCode`를 보낸다.

```http
POST /api/v1/auth/login/apple
Content-Type: application/json

{
  "authorizationCode": "<Apple 승인 응답의 일회용 코드>",
  "nonce": "<이 로그인 요청에 사용한 원본 nonce>"
}
```

응답은 기존 소셜 로그인과 같은 `accessToken`, `refreshToken`, `isTutorialCompleted`를 포함한다. Apple 인증 코드 교환이 완료된 뒤에는 같은 코드로 자동 재시도하지 않고 iOS에서 새 승인 요청을 시작한다. 계정 식별에는 Apple이 서명한 `sub`를 사용한다. 탈퇴와 암호화된 Apple 토큰의 폐기 작업 등록은 같은 DB 트랜잭션에서 처리한다. Apple 응답을 기다리지 않고 탈퇴를 완료하며, 전용 스케줄러가 Apple API 요청 실패 시 5분 후 다시 시도한다. 성공하면 저장한 암호문은 지운다. 폐기 또는 키 복구 대기 중에는 새 Apple 로그인에 409(`AUTH_006`)를 반환하고, 폐기 완료 전에 시작한 로그인 시도에는 새 Apple 인증이 필요하다.

## 배포

Apple 로그인 환경 변수는 `APPLE_CLIENT_ID`(iOS Bundle ID), `APPLE_TEAM_ID`, `APPLE_KEY_ID`이며 `APPLE_PRIVATE_KEY`는 PKCS#8 PEM 형식의 GitHub Actions Secret으로 등록한다. 개발·운영 배포는 네 값 중 하나라도 비어 있으면 컨테이너 교체 전에 실패한다. Apple 자격 증명 없이 로컬 백엔드를 실행하면 Apple 로그인 요청은 503을 반환한다.

Apple refresh token용으로 가족 초대와 별도의 32바이트 Base64 키를 사용하려면 `APPLE_TOKEN_ENCRYPTION_KEY` Secret을 지정한다. 비어 있으면 `FAMILY_INVITATION_TOKEN_ENCRYPTION_KEY`를 기본값으로 사용한다. 새 키로 교체할 때 기존 키를 `APPLE_TOKEN_PREVIOUS_ENCRYPTION_KEY`로 함께 설정하면 활성 사용자가 보유한 기존 토큰과 폐기 작업에 남은 토큰을 복호화할 수 있다. 이전 키는 해당 암호문이 재로그인으로 교체되거나 폐기될 때까지 유지한다.

현재 키와 이전 키로 토큰을 복호화할 수 없으면 암호문을 보존하고 자동 재시도를 중단한다. 애플리케이션의 `Apple 폐기 토큰을 복호화할 수 없습니다` 오류 로그를 확인하고 올바른 이전 키를 설정한 뒤 배포한다. 그 키로 복구할 작업의 `user_id`를 확인하고 아래 예시의 `123`을 해당 ID로 바꿔 다시 예약한다. 처리 후 `completed_at`이 채워지고 `encrypted_token`이 `NULL`인지 확인한다.

```sql
SELECT user_id
FROM apple_token_revocation
WHERE encrypted_token IS NOT NULL AND next_attempt_at IS NULL AND completed_at IS NULL;

UPDATE apple_token_revocation
SET next_attempt_at = UTC_TIMESTAMP(6)
WHERE user_id = 123
  AND encrypted_token IS NOT NULL AND next_attempt_at IS NULL AND completed_at IS NULL;
```

개발·운영 워크플로는 `GOOGLE_OAUTH_CLIENT_ID` 변수를 사용한다. 같은 Web Client ID를 사용할 때는 GitHub Actions 저장소 변수 하나에 등록한다. 환경마다 다른 값을 쓸 때는 `development`, `production` 환경에 같은 이름으로 각각 등록한다. 변수가 비어 있으면 배포 사전 검증에 실패한다.

V24는 원문 저장 컬럼을 제거하고 세션 정보를 도입한다. 기존 세션은 일괄 폐기하며 모든 사용자가 한 번 재로그인해야 한다. 구버전 서버는 새 스키마와 호환되지 않으므로 인증 요청을 중지하고 구버전 인스턴스를 종료한 뒤 migration 및 새 버전을 적용한다. 구버전·신버전 인스턴스를 혼용하는 롤링 배포는 지원하지 않는다.

배포 중 이전 컨테이너는 `<컨테이너명>-rollback` 이름으로 중지 상태에 보관한다. 새 컨테이너가 정상 상태에 도달하면 이전 컨테이너를 제거한다. 기동 또는 헬스체크에 실패하면 새 컨테이너를 종료한 뒤 Flyway 이력과 실제 DB 컬럼 및 제약 조건을 확인한다. 레이블이 없는 기존 컨테이너는 개발 V25, 운영 V21 스키마에서만 자동 복구하며 후속 마이그레이션의 DDL이 적용되지 않았는지 확인한다. V27 스키마에서는 `com.safemedi.identity-schema=provider-scoped-v1` 레이블이 붙은 컨테이너만 재시작한다. V28은 `provider-scoped-v2`, V29는 `provider-scoped-v3`, Apple 토큰 폐기의 키 복구 대기 상태를 추가한 V30은 `provider-scoped-v4` 레이블과 호환된다.

후속 마이그레이션이 일부 반영됐거나 DB 확인에 실패하면 이전 컨테이너를 중지 상태로 보관한다. 수동 복구 시 Flyway 이력과 실제 스키마를 확인하고, 호환 버전으로 전환하거나 스냅샷 복구 절차를 적용한다. 복구 후 헬스체크, 기존 리프레쉬 재발급, 같은 원본 ID를 가진 Kakao·Google 계정의 분리를 확인한다.

검증에는 JWT 단위 테스트, 인증 필터 및 서비스 테스트, H2 및 MySQL 8.4 기반 실제 트랜잭션·동시 요청 통합 테스트를 사용한다. MySQL 8.4에서 기존 토큰을 넣은 V6 스키마에 V24를 적용하여 원문 컬럼 제거와 기존 세션 폐기도 확인했다.

전체 테스트는 `./gradlew test`로 실행한다. MySQL 통합 테스트는 아래 환경변수를 지정하고 `./gradlew test --tests '*RefreshTokenRotationIntegrationTest' --rerun-tasks`로 실행한다.

- `SAF226_TEST_DB_URL`: 전용 테스트 DB의 JDBC URL
- `SAF226_TEST_DB_DRIVER`: `com.mysql.cj.jdbc.Driver`
- `SAF226_TEST_DB_USER`: 테스트 DB 사용자 (비밀번호는 Spring datasource 설정으로 전달)

통합 테스트는 `create-drop`으로 테이블을 생성·삭제하므로 폐기 가능한 테스트 DB만 사용한다.

검증 결과: 전체 테스트 369개 통과, MySQL 8.4 통합 테스트 7개 통과.
