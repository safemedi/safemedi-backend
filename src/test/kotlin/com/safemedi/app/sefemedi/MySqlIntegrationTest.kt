package com.safemedi.app.sefemedi

import com.safemedi.app.sefemedi.domain.auth.client.GoogleSocialLoginVerifier
import com.safemedi.app.sefemedi.domain.auth.client.KakaoSocialLoginVerifier
import com.safemedi.app.sefemedi.domain.auth.client.VerifiedSocialLogin
import com.safemedi.app.sefemedi.domain.auth.dto.SocialConnectionResponse
import com.safemedi.app.sefemedi.domain.auth.dto.SocialConnectionRequest
import com.safemedi.app.sefemedi.domain.auth.dto.SocialLoginRequest
import com.safemedi.app.sefemedi.domain.auth.entity.UsedRefreshToken
import com.safemedi.app.sefemedi.domain.auth.repository.UsedRefreshTokenRepository
import com.safemedi.app.sefemedi.domain.auth.service.AuthService
import com.safemedi.app.sefemedi.domain.auth.service.TestAuthService
import com.safemedi.app.sefemedi.domain.user.entity.SocialProvider
import com.safemedi.app.sefemedi.domain.user.repository.UserRepository
import com.safemedi.app.sefemedi.domain.user.service.UserService
import com.safemedi.app.sefemedi.domain.user.service.UserWithdrawalService
import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.error.ErrorCode
import com.safemedi.app.sefemedi.global.jwt.JwtProvider
import jakarta.persistence.EntityManager
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.Mockito.timeout
import org.mockito.Mockito.verify
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Tag("mysql")
@ActiveProfiles("test")
@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:tc:mysql:8.4:///safemedi",
    "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
    "spring.flyway.enabled=true",
    "spring.flyway.validate-migration-naming=true",
    "spring.jpa.hibernate.ddl-auto=validate",
    "app.test-login.enabled=true",
])
class MySqlIntegrationTest @Autowired constructor(
    private val flyway: Flyway,
    private val repository: UsedRefreshTokenRepository,
    private val testAuthService: TestAuthService,
    private val authService: AuthService,
    private val jwtProvider: JwtProvider,
    private val withdrawalService: UserWithdrawalService,
    private val transactions: TransactionTemplate,
    private val userService: UserService,
    private val entityManager: EntityManager,
) {
    @MockitoSpyBean
    private lateinit var userRepository: UserRepository

    @MockitoBean
    private lateinit var googleVerifier: GoogleSocialLoginVerifier

    @MockitoBean
    private lateinit var kakaoVerifier: KakaoSocialLoginVerifier

    @Test
    fun `빈 MySQL에 전체 마이그레이션을 적용하고 검증한다`() {
        flyway.validate()
        assertEquals(0, flyway.info().pending().size)
    }

    @Test
    @Transactional
    fun `신규 가입의 닉네임을 프로필에서 조회하고 중복 가입 시 유지한다`() {
        val socialId = "mysql-default-nickname-test"
        testAuthService.testLogin(socialId)

        val user = assertNotNull(userRepository.findBySocialProviderAndSocialId(SocialProvider.TEST, socialId))
        val userId = assertNotNull(user.id)
        val nickname = assertNotNull(userService.getMyProfile(userId).nickname)
        assertTrue(nickname.matches(Regex("[가-힣]{2,20}")))

        userRepository.insertSocialIdentityIfAbsent(
            socialProvider = SocialProvider.TEST.name,
            socialId = socialId,
            nickname = "기존과다른닉네임",
            now = LocalDateTime.now(),
        )
        entityManager.clear()
        testAuthService.testLogin(socialId)

        assertEquals(nickname, userService.getMyProfile(userId).nickname)
    }

    @Test
    fun `Google 로그인과 회원 탈퇴가 겹치면 탈퇴 완료 후 새 계정으로 로그인한다`() {
        val request = SocialLoginRequest(idToken = "mysql-google-withdraw")
        given(googleVerifier.provider).willReturn("google")
        given(googleVerifier.socialProvider).willReturn(SocialProvider.GOOGLE)
        given(googleVerifier.verify(request)).willReturn(VerifiedSocialLogin("mysql-google-withdraw"))

        fun loginId(): Long {
            val token = authService.login("google", request).accessToken
            return assertNotNull(jwtProvider.parseAccessToken(token)?.userId)
        }

        val originalId = loginId()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val login = checkNotNull(transactions.execute {
                // 탈퇴의 첫 잠금을 잡고 로그인도 같은 사용자 잠금을 요청할 때까지 기다린다.
                assertNotNull(userRepository.findActiveByIdForUpdate(originalId))
                val pending = executor.submit<Long> { loginId() }
                verify(userRepository, timeout(10000)).findByIdForUpdate(originalId)
                withdrawalService.withdrawMyAccount(originalId)
                pending
            })
            val newId = login.get(20, TimeUnit.SECONDS)
            assertTrue(originalId != newId)
            assertNotNull(userRepository.findById(originalId).orElseThrow().deletedAt)
            assertEquals(listOf("google"), authService.getConnections(newId).providers)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `두 사용자가 같은 소셜 계정을 동시에 연결하면 한 사용자에게만 연결된다`() {
        val request = SocialLoginRequest(idToken = "mysql-google-connect")
        given(googleVerifier.provider).willReturn("google")
        given(googleVerifier.socialProvider).willReturn(SocialProvider.GOOGLE)
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        given(googleVerifier.verify(request)).willAnswer {
            ready.countDown()
            check(start.await(10, TimeUnit.SECONDS))
            VerifiedSocialLogin("mysql-google-connect-subject")
        }
        given(kakaoVerifier.provider).willReturn("kakao")
        given(kakaoVerifier.socialProvider).willReturn(SocialProvider.KAKAO)
        val tokens = listOf("mysql-connect-first", "mysql-connect-second").map { subject ->
            val proof = SocialLoginRequest(accessToken = subject)
            given(kakaoVerifier.verify(proof)).willReturn(VerifiedSocialLogin(subject))
            val token = authService.login("kakao", proof).accessToken
            assertNotNull(jwtProvider.parseAccessToken(token)?.userId) to token
        }

        val executor = Executors.newFixedThreadPool(2)
        try {
            val requests = tokens.map { (userId, token) ->
                val subject = requireNotNull(userRepository.findById(userId).orElseThrow().socialId)
                val connection = SocialConnectionRequest("kakao", SocialLoginRequest(accessToken = subject), request)
                executor.submit<Result<SocialConnectionResponse>> {
                    runCatching { authService.connect(userId, token, "google", connection) }
                }
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS))
            start.countDown()
            val results = requests.map { it.get(20, TimeUnit.SECONDS) }
            assertEquals(1, results.count { it.isSuccess })
            val error = assertIs<BusinessException>(results.single { it.isFailure }.exceptionOrNull())
            assertEquals(ErrorCode.SOCIAL_ACCOUNT_ALREADY_CONNECTED, error.errorCode)

            val winner = tokens[results.indexOfFirst { it.isSuccess }].first
            val login = authService.login("google", request)
            assertEquals(winner, jwtProvider.parseAccessToken(login.accessToken)?.userId)
            assertEquals(setOf("google", "kakao"), authService.getConnections(winner).providers.toSet())
        } finally {
            start.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    @Transactional
    fun `만료 시각을 포함해 사용한 토큰만 정리한다`() {
        val now = Instant.parse("2026-01-01T00:00:00Z")
        repository.saveAllAndFlush(listOf(
            UsedRefreshToken("expired", "session", now),
            UsedRefreshToken("active", "session", now.plusSeconds(1)),
        ))

        assertEquals(1, repository.deleteExpired(now))
        assertNull(repository.findUsed("expired"))
        assertEquals("session", repository.findUsed("active")?.sessionId)
    }
}
