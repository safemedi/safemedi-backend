package com.safemedi.app.sefemedi.domain.auth.service

import com.safemedi.app.sefemedi.domain.auth.client.SocialLoginVerifier
import com.safemedi.app.sefemedi.domain.auth.entity.UsedRefreshToken
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.mockito.BDDMockito.given
import java.time.Instant

import com.safemedi.app.sefemedi.domain.auth.dto.TokenResponse
import com.safemedi.app.sefemedi.domain.auth.dto.LogoutRequest
import com.safemedi.app.sefemedi.domain.auth.entity.RefreshToken
import com.safemedi.app.sefemedi.domain.auth.repository.RefreshTokenRepository
import com.safemedi.app.sefemedi.domain.auth.repository.UsedRefreshTokenRepository
import com.safemedi.app.sefemedi.domain.user.entity.User
import com.safemedi.app.sefemedi.domain.user.repository.UserRepository
import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.jwt.JwtProvider
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(properties = [
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "spring.datasource.url=\${SAF226_TEST_DB_URL:jdbc:h2:mem:rotation;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=false;NON_KEYWORDS=USER}",
    "firebase.enabled=false",
    "spring.datasource.driver-class-name=\${SAF226_TEST_DB_DRIVER:org.h2.Driver}",
    "spring.datasource.username=\${SAF226_TEST_DB_USER:sa}",
])
@ActiveProfiles("test")
class RefreshTokenRotationIntegrationTest {
    @MockitoBean
    lateinit var blacklist: AccessTokenBlacklistService
    @MockitoBean
    lateinit var verifier: SocialLoginVerifier
    @Autowired lateinit var authService: AuthService
    @Autowired lateinit var jwtProvider: JwtProvider
    @Autowired lateinit var refreshTokens: RefreshTokenRepository
    @Autowired lateinit var usedTokens: UsedRefreshTokenRepository
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var transactionManager: PlatformTransactionManager

    private lateinit var original: TokenResponse
    private val socialId = "rotation-test"
    private fun <T> transaction(block: () -> T): T = TransactionTemplate(transactionManager).execute { block() }!!

    @BeforeEach
    fun prepare() {
        original = transaction {
            usedTokens.deleteAllInBatch()
            refreshTokens.deleteAllInBatch()
            val user = users.findBySocialId(socialId) ?: users.save(User(socialId = socialId))
            val access = jwtProvider.createAccessToken(socialId)
            val refresh = jwtProvider.createRefreshToken(socialId)
            refreshTokens.save(RefreshToken(user = user, tokenHash = TokenHash.of(refresh), accessTokenId = jwtProvider.getAccessTokenId(access)))
            TokenResponse(access, refresh)
        }
    }

    @Test
    fun `회전은 해시를 저장하고 이전 액세스를 즉시 무효화한다`() {
        val next = authService.reissue(original.refreshToken)
        assertNotEquals(original.refreshToken, next.refreshToken)
        assertFalse(refreshTokens.existsByAccessTokenIdAndRevokedFalse(jwtProvider.getAccessTokenId(original.accessToken)!!))
        assertTrue(refreshTokens.existsByAccessTokenIdAndRevokedFalse(jwtProvider.getAccessTokenId(next.accessToken)!!))
        transaction {
            val stored = refreshTokens.findByUser_Id(users.findBySocialId(socialId)!!.id!!)!!
            assertEquals(TokenHash.of(next.refreshToken), stored.tokenHash)
            assertNotEquals(next.refreshToken, stored.tokenHash)
            assertTrue(usedTokens.existsById(TokenHash.of(original.refreshToken)))
        }
    }

    @Test
    fun `재사용 오류가 발생해도 세션 폐기가 커밋된다`() {
        val next = authService.reissue(original.refreshToken)
        assertThrows(RefreshTokenReuseException::class.java) { authService.reissue(original.refreshToken) }
        assertFalse(refreshTokens.existsByAccessTokenIdAndRevokedFalse(jwtProvider.getAccessTokenId(next.accessToken)!!))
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
            assertFalse(refreshTokens.existsByAccessTokenIdAndRevokedFalse(jwtProvider.getAccessTokenId(next.accessToken)!!))
        } finally {
            start.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `새 로그인 세션은 이전 세션 토큰의 재사용으로 폐기되지 않는다`() {
        authService.reissue(original.refreshToken)
        given(verifier.resolveSocialId("social-token")).willReturn(socialId)
        val fresh = authService.login("kakao", "social-token")
        assertThrows(RefreshTokenReuseException::class.java) { authService.reissue(original.refreshToken) }
        assertTrue(refreshTokens.existsByAccessTokenIdAndRevokedFalse(jwtProvider.getAccessTokenId(fresh.accessToken)!!))
        authService.reissue(fresh.refreshToken)
    }

    @Test
    fun `로그아웃하면 액세스와 리프레쉬 모두 무효화된다`() {
        authService.logout(socialId, original.accessToken, LogoutRequest())
        assertFalse(refreshTokens.existsByAccessTokenIdAndRevokedFalse(jwtProvider.getAccessTokenId(original.accessToken)!!))
        assertThrows(BusinessException::class.java) { authService.reissue(original.refreshToken) }
    }
    @Test
    fun `미발급 리프레쉬 토큰은 거절하고 정상 세션을 유지한다`() {
        val unknown = jwtProvider.createRefreshToken(socialId)
        assertThrows(BusinessException::class.java) { authService.reissue(unknown) }
        assertTrue(refreshTokens.existsByAccessTokenIdAndRevokedFalse(jwtProvider.getAccessTokenId(original.accessToken)!!))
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
