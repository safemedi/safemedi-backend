package com.safemedi.app.sefemedi.domain.auth.service

import com.safemedi.app.sefemedi.domain.auth.client.AppleSignInClient
import com.safemedi.app.sefemedi.domain.auth.client.AppleTokenDecryptionException
import com.safemedi.app.sefemedi.domain.auth.client.GoogleSocialLoginVerifier
import com.safemedi.app.sefemedi.domain.auth.client.KakaoSocialLoginVerifier
import com.safemedi.app.sefemedi.domain.auth.client.VerifiedSocialLogin
import com.safemedi.app.sefemedi.domain.auth.dto.SocialConnectionRequest
import com.safemedi.app.sefemedi.domain.auth.dto.SocialLoginRequest
import com.safemedi.app.sefemedi.domain.auth.entity.UsedRefreshToken
import com.safemedi.app.sefemedi.domain.auth.entity.UserSocialAccount
import com.safemedi.app.sefemedi.domain.auth.repository.UserSocialAccountRepository
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.mockito.BDDMockito.given
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.verify
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

import com.safemedi.app.sefemedi.domain.auth.dto.TokenResponse
import com.safemedi.app.sefemedi.domain.auth.dto.LoginResponse
import com.safemedi.app.sefemedi.domain.auth.dto.LogoutRequest
import com.safemedi.app.sefemedi.domain.auth.entity.RefreshToken
import com.safemedi.app.sefemedi.domain.auth.repository.AppleTokenRevocationRepository
import com.safemedi.app.sefemedi.domain.auth.repository.RefreshTokenRepository
import com.safemedi.app.sefemedi.domain.auth.repository.UsedRefreshTokenRepository
import com.safemedi.app.sefemedi.domain.user.entity.SocialProvider
import com.safemedi.app.sefemedi.domain.user.entity.User
import com.safemedi.app.sefemedi.domain.user.repository.UserRepository
import com.safemedi.app.sefemedi.domain.user.service.UserWithdrawalService
import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.error.ErrorCode
import com.safemedi.app.sefemedi.global.jwt.JwtProvider
import com.safemedi.app.sefemedi.global.jwt.TokenParseResult
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.security.Keys
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.scheduling.TaskScheduler
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.Date

@SpringBootTest(properties = [
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "spring.datasource.url=\${SAF226_TEST_DB_URL:jdbc:h2:mem:rotation;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=false;NON_KEYWORDS=USER}",
    "firebase.enabled=false",
    "spring.datasource.driver-class-name=\${SAF226_TEST_DB_DRIVER:org.h2.Driver}",
    "spring.datasource.username=\${SAF226_TEST_DB_USER:sa}",
])
@ActiveProfiles("test")
@AutoConfigureMockMvc
class RefreshTokenRotationIntegrationTest {
    @MockitoBean
    lateinit var blacklist: AccessTokenBlacklistService
    @MockitoBean
    lateinit var verifier: KakaoSocialLoginVerifier
    @MockitoBean
    lateinit var googleVerifier: GoogleSocialLoginVerifier
    @MockitoBean
    lateinit var appleVerifier: AppleSignInClient
    @Autowired lateinit var appleRevocations: AppleTokenRevocationRepository
    @Autowired lateinit var appleRevocationService: AppleTokenRevocationService
    @Autowired lateinit var withdrawalService: UserWithdrawalService
    @Autowired lateinit var authService: AuthService
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var jwtProvider: JwtProvider
    @Autowired lateinit var refreshTokens: RefreshTokenRepository
    @Autowired lateinit var usedTokens: UsedRefreshTokenRepository
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var socialAccounts: UserSocialAccountRepository
    @Autowired lateinit var transactionManager: PlatformTransactionManager
    @Autowired @Qualifier("taskScheduler") lateinit var defaultScheduler: TaskScheduler
    @Value("\${jwt.secret}") private lateinit var jwtSecret: String

    private lateinit var original: TokenResponse
    private var userId = 0L
    private val socialId = "rotation-test"
    private fun <T> transaction(block: () -> T): T = TransactionTemplate(transactionManager).execute { block() }!!

    @BeforeEach
    fun prepare() {
        original = transaction {
            usedTokens.deleteAllInBatch()
            refreshTokens.deleteAllInBatch()
            val user = users.findBySocialProviderAndSocialId(SocialProvider.KAKAO, socialId)
                ?: users.save(User(socialId = socialId, socialProvider = SocialProvider.KAKAO)).also {
                    registerKakaoAccount(socialId, requireNotNull(it.id))
                }
            userId = requireNotNull(user.id)
            val access = jwtProvider.createAccessToken(userId)
            val refresh = jwtProvider.createRefreshToken(userId)
            refreshTokens.save(RefreshToken(user = user, tokenHash = TokenHash.of(refresh), accessTokenId = jwtProvider.getAccessTokenId(access)))
            TokenResponse(access, refresh)
        }
    }

    @Test
    fun `회전은 해시를 저장하고 이전 액세스를 즉시 무효화한다`() {
        val next = authService.reissue(original.refreshToken)
        assertNotEquals(original.refreshToken, next.refreshToken)
        assertNull(refreshTokens.findActiveUserIdByAccessTokenId(jwtProvider.getAccessTokenId(original.accessToken)!!))
        assertEquals(userId, refreshTokens.findActiveUserIdByAccessTokenId(jwtProvider.getAccessTokenId(next.accessToken)!!))
        transaction {
            val stored = refreshTokens.findByUser_Id(userId)!!
            assertEquals(TokenHash.of(next.refreshToken), stored.tokenHash)
            assertNotEquals(next.refreshToken, stored.tokenHash)
            assertTrue(usedTokens.existsById(TokenHash.of(original.refreshToken)))
        }
    }

    @Test
    fun `기존 리프레쉬 토큰은 저장된 세션을 통해 새 사용자 ID 토큰으로 회전한다`() {
        val legacy = Jwts.builder().subject("google:123456")
            .claim("tokenType", "refresh").expiration(Date.from(Instant.now().plusSeconds(60)))
            .signWith(Keys.hmacShaKeyFor("$jwtSecret:refresh".toByteArray())).compact()
        transaction {
            requireNotNull(refreshTokens.findByUser_Id(userId)).tokenHash = TokenHash.of(legacy)
        }
        assertNull((jwtProvider.parseToken(legacy) as TokenParseResult.Success).userId)

        val next = authService.reissue(legacy)

        assertEquals(userId, jwtProvider.parseAccessToken(next.accessToken)?.userId)
        assertEquals(userId, (jwtProvider.parseToken(next.refreshToken) as TokenParseResult.Success).userId)
        assertThrows(RefreshTokenReuseException::class.java) { authService.reissue(legacy) }
        assertNull(refreshTokens.findActiveUserIdByAccessTokenId(requireNotNull(jwtProvider.getAccessTokenId(next.accessToken))))
    }

    @Test
    fun `재사용 오류가 발생해도 세션 폐기가 커밋된다`() {
        val next = authService.reissue(original.refreshToken)
        assertThrows(RefreshTokenReuseException::class.java) { authService.reissue(original.refreshToken) }
        assertNull(refreshTokens.findActiveUserIdByAccessTokenId(jwtProvider.getAccessTokenId(next.accessToken)!!))
        assertThrows(BusinessException::class.java) { authService.reissue(next.refreshToken) }
    }

    @Test
    fun `동일 토큰 동시 요청은 하나만 성공하고 재사용으로 세션을 폐기한다`() {
        val executor = Executors.newFixedThreadPool(2)
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        try {
            val futures = (1..2).map {
                executor.submit<Result<TokenResponse>> {
                    ready.countDown()
                    check(start.await(10, TimeUnit.SECONDS))
                    runCatching { authService.reissue(original.refreshToken) }
                }
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS))
            start.countDown()
            val results = futures.map { it.get(20, TimeUnit.SECONDS) }
            assertEquals(1, results.count { it.isSuccess })
            assertInstanceOf(RefreshTokenReuseException::class.java, results.single { it.isFailure }.exceptionOrNull())
            val next = results.single { it.isSuccess }.getOrThrow()
            assertNull(refreshTokens.findActiveUserIdByAccessTokenId(jwtProvider.getAccessTokenId(next.accessToken)!!))
        } finally {
            start.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `새 로그인 세션은 이전 세션 토큰의 재사용으로 폐기되지 않는다`() {
        authService.reissue(original.refreshToken)
        val request = SocialLoginRequest(accessToken = "social-token")
        given(verifier.provider).willReturn("kakao")
        given(verifier.socialProvider).willReturn(SocialProvider.KAKAO)
        given(verifier.verify(request)).willReturn(VerifiedSocialLogin(socialId))
        val fresh = authService.login("kakao", request)
        assertThrows(RefreshTokenReuseException::class.java) { authService.reissue(original.refreshToken) }
        assertEquals(userId, refreshTokens.findActiveUserIdByAccessTokenId(jwtProvider.getAccessTokenId(fresh.accessToken)!!))
        authService.reissue(fresh.refreshToken)
    }

    @Test
    fun `Kakao 로그인은 신규와 기존 계정에 공급자를 기록하고 사용자 식별자를 유지한다`() {
        val existing = users.save(User(socialId = "34001", socialProvider = SocialProvider.LEGACY, isTutorialCompleted = true))
        registerKakaoAccount("34001", requireNotNull(existing.id))
        val existingRequest = SocialLoginRequest(accessToken = "existing-kakao-token")
        val newRequest = SocialLoginRequest(accessToken = "new-kakao-token")
        given(verifier.provider).willReturn("kakao")
        given(verifier.socialProvider).willReturn(SocialProvider.KAKAO)
        given(verifier.verify(existingRequest)).willReturn(VerifiedSocialLogin("34001"))
        given(verifier.verify(newRequest)).willReturn(VerifiedSocialLogin("34002"))

        val existingLogin = authService.login("kakao", existingRequest)
        val newLogin = authService.login("kakao", newRequest)

        val updated = requireNotNull(users.findBySocialProviderAndSocialId(SocialProvider.KAKAO, "34001"))
        assertEquals(existing.id, updated.id)
        assertEquals(SocialProvider.KAKAO, updated.socialProvider)
        assertTrue(existingLogin.isTutorialCompleted)
        assertEquals(existing.id, jwtProvider.parseAccessToken(existingLogin.accessToken)?.userId)
        val created = requireNotNull(users.findBySocialProviderAndSocialId(SocialProvider.KAKAO, "34002"))
        assertEquals(SocialProvider.KAKAO, created.socialProvider)
        assertEquals(created.id, jwtProvider.parseAccessToken(newLogin.accessToken)?.userId)
    }

    @Test
    fun `별도 연동한 Kakao 계정으로 로그인해도 다른 사용자의 기존 식별자를 가져오지 않는다`() {
        val existing = users.save(User(socialId = "shared-id", socialProvider = SocialProvider.KAKAO))
        registerKakaoAccount("shared-id", requireNotNull(existing.id))
        val legacy = users.save(User(socialId = "shared-id", socialProvider = SocialProvider.LEGACY))
        registerKakaoAccount("linked-id", requireNotNull(legacy.id))
        val request = SocialLoginRequest(accessToken = "linked-kakao")
        given(verifier.provider).willReturn("kakao")
        given(verifier.socialProvider).willReturn(SocialProvider.KAKAO)
        given(verifier.verify(request)).willReturn(VerifiedSocialLogin("linked-id"))

        val login = authService.login("kakao", request)

        assertEquals(legacy.id, jwtProvider.parseAccessToken(login.accessToken)?.userId)
        assertEquals(legacy.id, users.findBySocialProviderAndSocialId(SocialProvider.LEGACY, "shared-id")?.id)
        assertEquals(existing.id, users.findBySocialProviderAndSocialId(SocialProvider.KAKAO, "shared-id")?.id)
    }

    @Test
    fun `Google 로그인은 Kakao 계정과 구분해 가입하고 재로그인과 재발급을 지원한다`() {
        val kakao = users.save(User(socialId = "123456", socialProvider = SocialProvider.KAKAO))
        val request = SocialLoginRequest(idToken = "google-token")
        given(googleVerifier.provider).willReturn("google")
        given(googleVerifier.socialProvider).willReturn(SocialProvider.GOOGLE)
        given(googleVerifier.verify(request)).willReturn(VerifiedSocialLogin("123456"))

        val firstLogin = authService.login("GOOGLE", request)
        val google = requireNotNull(users.findBySocialProviderAndSocialId(SocialProvider.GOOGLE, "123456"))
        assertNotEquals(kakao.id, google.id)
        assertEquals(SocialProvider.GOOGLE, google.socialProvider)
        assertEquals(google.id, jwtProvider.parseAccessToken(firstLogin.accessToken)?.userId)
        assertFalse(firstLogin.isTutorialCompleted)
        transaction {
            requireNotNull(users.findBySocialProviderAndSocialId(SocialProvider.GOOGLE, "123456")).isTutorialCompleted = true
        }

        val nextLogin = authService.login("google", request)
        assertEquals(google.id, users.findBySocialProviderAndSocialId(SocialProvider.GOOGLE, "123456")?.id)
        assertTrue(nextLogin.isTutorialCompleted)
        val reissued = authService.reissue(nextLogin.refreshToken)
        assertEquals(google.id, jwtProvider.parseAccessToken(reissued.accessToken)?.userId)
    }

    @Test
    fun `기존 계정 인증이 없거나 다른 사용자의 인증이면 소셜 계정을 연결하지 않는다`() {
        val target = SocialLoginRequest(idToken = "unlinked")
        given(googleVerifier.provider).willReturn("google")
        given(googleVerifier.socialProvider).willReturn(SocialProvider.GOOGLE)
        given(googleVerifier.verify(target)).willReturn(VerifiedSocialLogin("unlinked"))
        given(verifier.provider).willReturn("kakao")
        given(verifier.socialProvider).willReturn(SocialProvider.KAKAO)
        given(verifier.verify(SocialLoginRequest(accessToken = "other"))).willReturn(VerifiedSocialLogin("other"))
        val other = users.save(User(socialId = "other", socialProvider = SocialProvider.KAKAO))
        registerKakaoAccount("other", requireNotNull(other.id))

        fun connect(body: String) = mockMvc.perform(post("/api/v1/auth/connections/google")
            .header("Authorization", "Bearer ${original.accessToken}")
            .contentType(MediaType.APPLICATION_JSON)
            .content(body))

        connect("""{"idToken":"unlinked"}""").andExpect(status().isBadRequest)
        connect("""{"existingProvider":"kakao","existingAccount":{"accessToken":"other"},"targetAccount":{"idToken":"unlinked"}}""")
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_009"))
        assertNull(socialAccounts.findByProviderAndProviderSubject(SocialProvider.GOOGLE, "unlinked"))
    }

    @Test
    fun `연결된 Google 계정으로 로그인하면 기존 사용자 데이터와 세션을 사용한다`() {
        val googleRequest = SocialLoginRequest(idToken = "connect-google-token")
        given(googleVerifier.provider).willReturn("google")
        given(googleVerifier.socialProvider).willReturn(SocialProvider.GOOGLE)
        given(googleVerifier.verify(googleRequest)).willReturn(VerifiedSocialLogin("connect-google-subject"))
        transaction { requireNotNull(users.findActiveById(userId)).isTutorialCompleted = true }

        given(verifier.provider).willReturn("kakao")
        given(verifier.socialProvider).willReturn(SocialProvider.KAKAO)
        given(verifier.verify(SocialLoginRequest(accessToken = "proof"))).willReturn(VerifiedSocialLogin(socialId))
        mockMvc.perform(post("/api/v1/auth/connections/google")
            .header("Authorization", "Bearer ${original.accessToken}")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"existingProvider":"kakao","existingAccount":{"accessToken":"proof"},"targetAccount":{"idToken":"connect-google-token"}}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.provider").value("google"))
        mockMvc.perform(get("/api/v1/auth/connections")
            .header("Authorization", "Bearer ${original.accessToken}"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.providers", org.hamcrest.Matchers.containsInAnyOrder("google", "kakao")))
        assertEquals(userId, refreshTokens.findActiveUserIdByAccessTokenId(
            requireNotNull(jwtProvider.getAccessTokenId(original.accessToken)),
        ))

        val login = authService.login("google", googleRequest)
        assertEquals(userId, jwtProvider.parseAccessToken(login.accessToken)?.userId)
        assertTrue(login.isTutorialCompleted)
        assertNull(users.findBySocialProviderAndSocialId(SocialProvider.GOOGLE, "connect-google-subject"))
    }

    @Test
    fun `Google 회원 탈퇴 직후 Kakao 계정에 같은 Google 계정을 연결할 수 있다`() {
        val subject = "google-withdrawal-subject"
        val googleRequest = SocialLoginRequest(idToken = "google-withdrawal-token")
        given(googleVerifier.provider).willReturn("google")
        given(googleVerifier.socialProvider).willReturn(SocialProvider.GOOGLE)
        given(googleVerifier.verify(googleRequest)).willReturn(VerifiedSocialLogin(subject))

        val kakaoRequest = SocialLoginRequest(accessToken = "kakao-for-google-withdrawal")
        given(verifier.provider).willReturn("kakao")
        given(verifier.socialProvider).willReturn(SocialProvider.KAKAO)
        given(verifier.verify(kakaoRequest)).willReturn(VerifiedSocialLogin("kakao-for-google-withdrawal"))
        val kakaoLogin = authService.login("kakao", kakaoRequest)
        val kakaoUserId = requireNotNull(jwtProvider.parseAccessToken(kakaoLogin.accessToken)?.userId)

        val googleLogin = authService.login("google", googleRequest)
        val googleUserId = requireNotNull(jwtProvider.parseAccessToken(googleLogin.accessToken)?.userId)
        assertNotEquals(kakaoUserId, googleUserId)

        fun connectGoogle() = mockMvc.perform(
            post("/api/v1/auth/connections/google")
                .header("Authorization", "Bearer ${kakaoLogin.accessToken}")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"existingProvider":"kakao","existingAccount":{"accessToken":"kakao-for-google-withdrawal"},"targetAccount":{"idToken":"google-withdrawal-token"}}"""),
        )
        connectGoogle()
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("AUTH_007"))

        mockMvc.perform(delete("/api/v1/users/me")
            .header("Authorization", "Bearer ${googleLogin.accessToken}"))
            .andExpect(status().isOk)

        assertNotNull(users.findById(googleUserId).orElseThrow().deletedAt)
        assertNull(users.findBySocialProviderAndSocialId(SocialProvider.GOOGLE, subject))
        assertNull(socialAccounts.findByProviderAndProviderSubject(SocialProvider.GOOGLE, subject))

        connectGoogle().andExpect(status().isOk)
        val linkedLogin = authService.login("google", googleRequest)
        assertEquals(kakaoUserId, jwtProvider.parseAccessToken(linkedLogin.accessToken)?.userId)
        assertEquals(setOf("google", "kakao"), authService.getConnections(kakaoUserId).providers.toSet())
    }

    @Test
    fun `Kakao 계정에 연결한 Apple 토큰도 회원 탈퇴 시 폐기한다`() {
        val kakaoRequest = SocialLoginRequest(accessToken = "kakao-for-apple")
        val appleRequest = SocialLoginRequest(authorizationCode = "connect-apple-code")
        given(verifier.provider).willReturn("kakao")
        given(verifier.socialProvider).willReturn(SocialProvider.KAKAO)
        given(verifier.verify(kakaoRequest)).willReturn(VerifiedSocialLogin("kakao-for-apple"))
        given(appleVerifier.provider).willReturn("apple")
        given(appleVerifier.socialProvider).willReturn(SocialProvider.APPLE)
        given(appleVerifier.verify(appleRequest)).willReturn(VerifiedSocialLogin("connect-apple-subject", "linked-apple-token"))

        val login = authService.login("kakao", kakaoRequest)
        val accountId = requireNotNull(jwtProvider.parseAccessToken(login.accessToken)?.userId)
        authService.connect(
            accountId, login.accessToken, "apple", SocialConnectionRequest("kakao", kakaoRequest, appleRequest),
        )
        withdrawalService.withdrawMyAccount(accountId)

        assertEquals("linked-apple-token", appleRevocations.findById(accountId).orElseThrow().encryptedToken)
        assertEquals(ErrorCode.APPLE_REVOCATION_PENDING, assertThrows(BusinessException::class.java) {
            authService.login("apple", appleRequest)
        }.errorCode)
    }

    private fun registerKakaoAccount(subject: String, ownerId: Long) {
        socialAccounts.save(UserSocialAccount(SocialProvider.KAKAO, subject).apply { assignTo(ownerId) })
    }

    @Test
    fun `Apple 로그인은 공급자별로 계정을 구분하고 재로그인 시 갱신 토큰을 교체한다`() {
        val subject = "apple-shared-subject"
        val google = users.save(User(socialId = subject, socialProvider = SocialProvider.GOOGLE))
        val firstRequest = SocialLoginRequest(authorizationCode = "first-code")
        val nextRequest = SocialLoginRequest(authorizationCode = "next-code")
        given(appleVerifier.provider).willReturn("apple")
        given(appleVerifier.socialProvider).willReturn(SocialProvider.APPLE)
        given(appleVerifier.verify(firstRequest)).willReturn(VerifiedSocialLogin(subject, "first-encrypted-token"))
        given(appleVerifier.verify(nextRequest)).willReturn(VerifiedSocialLogin(subject, "next-encrypted-token"))

        val firstLogin = authService.login("apple", firstRequest)
        val apple = requireNotNull(users.findBySocialProviderAndSocialId(SocialProvider.APPLE, subject))
        assertNotEquals(google.id, apple.id)
        assertEquals("first-encrypted-token", apple.encryptedAppleRefreshToken)
        assertEquals(apple.id, jwtProvider.parseAccessToken(firstLogin.accessToken)?.userId)

        val nextLogin = authService.login("apple", nextRequest)
        val updated = requireNotNull(users.findBySocialProviderAndSocialId(SocialProvider.APPLE, subject))
        assertEquals(apple.id, updated.id)
        assertEquals("next-encrypted-token", updated.encryptedAppleRefreshToken)
        val reissued = authService.reissue(nextLogin.refreshToken)
        assertEquals(apple.id, jwtProvider.parseAccessToken(reissued.accessToken)?.userId)
    }

    @Test
    fun `Apple 장애에도 탈퇴하고 폐기 전에 시작한 로그인으로 세션을 발급하지 않는다`() {
        val subject = "apple-withdrawal-race"
        val first = SocialLoginRequest(authorizationCode = "apple-initial")
        val stale = SocialLoginRequest(authorizationCode = "apple-in-flight")
        val pending = SocialLoginRequest(authorizationCode = "apple-pending")
        val fresh = SocialLoginRequest(authorizationCode = "apple-fresh")
        given(appleVerifier.provider).willReturn("apple")
        given(appleVerifier.socialProvider).willReturn(SocialProvider.APPLE)
        given(appleVerifier.verify(first)).willReturn(VerifiedSocialLogin(subject, "original-encrypted-token"))
        given(appleVerifier.verify(fresh)).willReturn(VerifiedSocialLogin(subject, "fresh-encrypted-token"))
        given(appleVerifier.verify(pending)).willReturn(VerifiedSocialLogin(subject, "pending-encrypted-token"))
        doThrow(BusinessException(ErrorCode.APPLE_LOGIN_UNAVAILABLE))
            .doThrow(AppleTokenDecryptionException()).doNothing()
            .`when`(appleVerifier).revoke("original-encrypted-token")

        authService.login("apple", first)
        val appleUserId = requireNotNull(users.findBySocialProviderAndSocialId(SocialProvider.APPLE, subject)?.id)
        val verifying = CountDownLatch(1)
        val resume = CountDownLatch(1)
        given(appleVerifier.verify(stale)).willAnswer {
            verifying.countDown()
            check(resume.await(20, TimeUnit.SECONDS))
            VerifiedSocialLogin(subject, "stale-encrypted-token")
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val inFlight = executor.submit<Result<LoginResponse>> { runCatching { authService.login("apple", stale) } }
            assertTrue(verifying.await(10, TimeUnit.SECONDS))
            withdrawalService.withdrawMyAccount(appleUserId)
            assertNull(users.findActiveById(appleUserId))
            transaction { assertNull(refreshTokens.findByUser_Id(appleUserId)) }
            assertEquals("original-encrypted-token", appleRevocations.findById(appleUserId).orElseThrow().encryptedToken)
            verify(appleVerifier, never()).revoke("original-encrypted-token")

            appleRevocationService.processDueRevocations()
            val failed = appleRevocations.findById(appleUserId).orElseThrow()
            assertNull(failed.completedAt)
            assertNotNull(failed.nextAttemptAt)
            assertEquals(ErrorCode.APPLE_REVOCATION_PENDING, assertThrows(BusinessException::class.java) {
                authService.login("apple", pending)
            }.errorCode)

            transaction {
                appleRevocations.findForUpdate(appleUserId)!!.retryAt(LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1))
            }
            appleRevocationService.processDueRevocations()
            val awaitingKey = appleRevocations.findById(appleUserId).orElseThrow()
            assertEquals("original-encrypted-token", awaitingKey.encryptedToken)
            assertNull(awaitingKey.nextAttemptAt)
            assertNull(awaitingKey.completedAt)
            appleRevocationService.processDueRevocations()
            verify(appleVerifier, times(2)).revoke("original-encrypted-token")
            assertEquals(ErrorCode.APPLE_REVOCATION_PENDING, assertThrows(BusinessException::class.java) {
                authService.login("apple", pending)
            }.errorCode)

            transaction {
                appleRevocations.findForUpdate(appleUserId)!!.retryAt(LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1))
            }
            appleRevocationService.processDueRevocations()
            val completed = appleRevocations.findById(appleUserId).orElseThrow()
            assertNotNull(completed.completedAt)
            assertNull(completed.encryptedToken)

            val newSession = authService.login("apple", fresh)
            resume.countDown()
            val failure = assertInstanceOf(BusinessException::class.java, inFlight.get(10, TimeUnit.SECONDS).exceptionOrNull())
            assertEquals(ErrorCode.INVALID_TOKEN, failure.errorCode)
            assertEquals("fresh-encrypted-token", users.findActiveById(appleUserId)?.encryptedAppleRefreshToken)
            assertEquals(appleUserId, jwtProvider.parseAccessToken(authService.reissue(newSession.refreshToken).accessToken)?.userId)
        } finally {
            resume.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `Apple 폐기 작업이 대기 중에도 기본 스케줄러는 작업을 실행한다`() {
        val appleThread = CompletableFuture<String>()
        val resumeApple = CountDownLatch(1)
        given(appleVerifier.isConfigured()).willAnswer {
            appleThread.complete(Thread.currentThread().name)
            resumeApple.await(15, TimeUnit.SECONDS)
            false
        }

        try {
            assertTrue(appleThread.get(12, TimeUnit.SECONDS).startsWith("apple-revocation-"))
            val defaultThread = CompletableFuture<String>()
            defaultScheduler.schedule({ defaultThread.complete(Thread.currentThread().name) }, Instant.now())
            assertFalse(defaultThread.get(3, TimeUnit.SECONDS).startsWith("apple-revocation-"))
        } finally {
            resumeApple.countDown()
        }
    }

    @Test
    fun `동시에 첫 로그인하면 동일한 소셜 계정은 한 번만 생성하고 다른 계정은 별도로 생성한다`() {
        val first = SocialLoginRequest(idToken = "concurrent-first-token")
        val second = SocialLoginRequest(idToken = "concurrent-second-token")
        val different = SocialLoginRequest(idToken = "concurrent-different-token")
        val ready = CountDownLatch(3)
        val start = CountDownLatch(1)
        given(googleVerifier.provider).willReturn("google")
        given(googleVerifier.socialProvider).willReturn(SocialProvider.GOOGLE)
        for ((request, subject) in listOf(first to "34101", second to "34101", different to "34102")) {
            given(googleVerifier.verify(request)).willAnswer {
                ready.countDown()
                check(start.await(10, TimeUnit.SECONDS))
                VerifiedSocialLogin(subject)
            }
        }

        val executor = Executors.newFixedThreadPool(3)
        try {
            val futures = listOf(first, second, different).map { request ->
                executor.submit<LoginResponse> { authService.login("google", request) }
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS))
            start.countDown()
            val logins = futures.map { it.get(20, TimeUnit.SECONDS) }
            val shared = requireNotNull(users.findBySocialProviderAndSocialId(SocialProvider.GOOGLE, "34101"))
            val other = requireNotNull(users.findBySocialProviderAndSocialId(SocialProvider.GOOGLE, "34102"))
            assertNotEquals(shared.id, other.id)
            assertNotNull(shared.createdAt)
            assertEquals(listOf(shared.id, shared.id, other.id), logins.map {
                jwtProvider.parseAccessToken(it.accessToken)?.userId
            })
            assertEquals(1, logins.take(2).count {
                refreshTokens.findActiveUserIdByAccessTokenId(requireNotNull(jwtProvider.getAccessTokenId(it.accessToken))) == shared.id
            })
        } finally {
            start.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `로그아웃하면 액세스와 리프레쉬 모두 무효화된다`() {
        authService.logout(userId, original.accessToken, LogoutRequest())
        assertNull(refreshTokens.findActiveUserIdByAccessTokenId(jwtProvider.getAccessTokenId(original.accessToken)!!))
        assertThrows(BusinessException::class.java) { authService.reissue(original.refreshToken) }
    }
    @Test
    fun `미발급 리프레쉬 토큰은 거절하고 정상 세션을 유지한다`() {
        val unknown = jwtProvider.createRefreshToken(userId)
        assertThrows(BusinessException::class.java) { authService.reissue(unknown) }
        assertEquals(userId, refreshTokens.findActiveUserIdByAccessTokenId(jwtProvider.getAccessTokenId(original.accessToken)!!))
        authService.reissue(original.refreshToken)
    }
    @Test
    fun `사용 이력 정리는 만료된 토큰만 제거한다`() {
        val now = Instant.now()
        transaction {
            usedTokens.save(UsedRefreshToken("a".repeat(64), "session", now.minusSeconds(1)))
            usedTokens.save(UsedRefreshToken("b".repeat(64), "session", now.plusSeconds(60)))
            usedTokens.flush()
            assertEquals(1, usedTokens.deleteExpired(now))
        }
        assertFalse(usedTokens.existsById("a".repeat(64)))
        assertTrue(usedTokens.existsById("b".repeat(64)))
    }
}
