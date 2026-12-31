package com.safemedi.app.sefemedi.domain.auth.service

import com.safemedi.app.sefemedi.domain.auth.client.SocialLoginVerifier
import com.safemedi.app.sefemedi.domain.auth.client.VerifiedSocialLogin
import com.safemedi.app.sefemedi.domain.auth.dto.SocialConnectionRequest
import com.safemedi.app.sefemedi.domain.auth.dto.SocialLoginRequest
import com.safemedi.app.sefemedi.domain.auth.entity.RefreshToken
import com.safemedi.app.sefemedi.domain.auth.entity.UserSocialAccount
import com.safemedi.app.sefemedi.domain.auth.repository.UserSocialAccountRepository
import com.safemedi.app.sefemedi.domain.auth.dto.LogoutRequest
import com.safemedi.app.sefemedi.domain.auth.repository.RefreshTokenRepository
import com.safemedi.app.sefemedi.domain.user.entity.SocialProvider
import com.safemedi.app.sefemedi.domain.user.entity.User
import com.safemedi.app.sefemedi.domain.user.entity.UserDevice
import com.safemedi.app.sefemedi.domain.user.repository.UserRepository
import com.safemedi.app.sefemedi.domain.user.repository.UserDeviceRepository
import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.error.ErrorCode
import com.safemedi.app.sefemedi.global.jwt.AccessTokenIdentity
import com.safemedi.app.sefemedi.global.jwt.JwtProvider
import com.safemedi.app.sefemedi.global.jwt.TokenParseResult
import io.jsonwebtoken.ExpiredJwtException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.BDDMockito.given
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date
import org.mockito.Mockito.times

class AuthServiceTest {

    private val clock = Clock.fixed(Instant.now(), ZoneOffset.UTC)
    private val usedRefreshTokenRepository = mock(com.safemedi.app.sefemedi.domain.auth.repository.UsedRefreshTokenRepository::class.java)
    private lateinit var jwtProvider: JwtProvider
    private lateinit var userRepository: UserRepository
    private lateinit var socialAccountRepository: UserSocialAccountRepository
    private lateinit var refreshTokenRepository: RefreshTokenRepository
    private lateinit var accessTokenBlacklistService: AccessTokenBlacklistService
    private lateinit var socialLoginVerifier: SocialLoginVerifier
    private lateinit var userDeviceRepository: UserDeviceRepository
    private lateinit var authService: AuthService

    @BeforeEach
    fun setUp() {
        jwtProvider = mock(JwtProvider::class.java)
        userRepository = mock(UserRepository::class.java)
        socialAccountRepository = mock(UserSocialAccountRepository::class.java)
        refreshTokenRepository = mock(RefreshTokenRepository::class.java)
        accessTokenBlacklistService = mock(AccessTokenBlacklistService::class.java)
        userDeviceRepository = mock(UserDeviceRepository::class.java)
        socialLoginVerifier = object : SocialLoginVerifier {
            override val provider = "kakao"
            override val socialProvider = SocialProvider.KAKAO

            override fun verify(request: SocialLoginRequest): VerifiedSocialLogin {
                return VerifiedSocialLogin(if (request.accessToken == "proof") "existing" else "4903042739")
            }
        }

        val transactionManager = mock(PlatformTransactionManager::class.java)
        given(transactionManager.getTransaction(any())).willAnswer { SimpleTransactionStatus() }

        given(socialAccountRepository.findOwnerId(SocialProvider.KAKAO, "existing")).willReturn(1L)
        authService = AuthService(
            usedRefreshTokenRepository = usedRefreshTokenRepository,
            jwtProvider = jwtProvider,
            clock = clock,
            userRepository = userRepository,
            refreshTokenRepository = refreshTokenRepository,
            accessTokenBlacklistService = accessTokenBlacklistService,
            socialLoginVerifiers = listOf(socialLoginVerifier),
            userDeviceRepository = userDeviceRepository,
            appleTokenRevocationService = mock(AppleTokenRevocationService::class.java),
            socialAccountRepository = socialAccountRepository,
            transactionManager = transactionManager,
        )
    }

    private val connectionRequest = SocialConnectionRequest(
        existingProvider = "kakao",
        existingAccount = SocialLoginRequest(accessToken = "proof"),
        targetAccount = SocialLoginRequest(),
    )

    private fun givenValidLogoutAccessToken(
        userId: Long = 1L,
        accessToken: String = "access-token",
    ): Instant {
        val expiresAt = Date(System.currentTimeMillis() + 60_000)

        given(jwtProvider.parseAccessToken(accessToken)).willReturn(AccessTokenIdentity("access-id", userId))
        given(jwtProvider.getExpiration(accessToken)).willReturn(expiresAt)
        given(accessTokenBlacklistService.contains(accessToken)).willReturn(false)
        given(refreshTokenRepository.findActiveUserIdByAccessTokenId("access-id")).willReturn(1L)

        return expiresAt.toInstant()
    }

    @Test
    fun `login creates a user and returns JWT tokens`() {
        val savedUser = User(
            id = 1L,
            socialId = "4903042739",
            isTutorialCompleted = false,
        )

        val account = givenKakaoAccount()
        given(userRepository.save(any(User::class.java))).willReturn(savedUser)
        given(jwtProvider.createAccessToken(1L)).willReturn("app-access-token")
        given(jwtProvider.createRefreshToken(1L)).willReturn("app-refresh-token")
        given(refreshTokenRepository.findByUser_Id(1L)).willReturn(null)
        given(refreshTokenRepository.save(any(RefreshToken::class.java))).willReturn(
            RefreshToken(
                user = savedUser,
                tokenHash = "app-refresh-token",
            )
        )

        val response = authService.login(
            provider = "kakao",
            request = SocialLoginRequest(accessToken = "kakao-access-token"),
        )

        assertEquals("app-access-token", response.accessToken)
        assertEquals("app-refresh-token", response.refreshToken)
        assertEquals(false, response.isTutorialCompleted)
        val insert = mockingDetails(userRepository).invocations.single { it.method.name == "save" }
        val newUser = insert.getArgument<User>(0)
        assertEquals(SocialProvider.KAKAO, newUser.socialProvider)
        assertEquals("4903042739", newUser.socialId)
        assertTrue(newUser.nickname.orEmpty().matches(Regex("[가-힣]{2,20}")))
        assertEquals(1L, account.userId)
    }

    @Test
    fun `login rejects unsupported provider`() {
        val exception = assertThrows(BusinessException::class.java) {
            authService.login(
                provider = "naver",
                request = SocialLoginRequest(accessToken = "kakao-access-token"),
            )
        }

        assertEquals(ErrorCode.UNSUPPORTED_SOCIAL_LOGIN_PROVIDER, exception.errorCode)
    }

    @Test
    fun `이미 연결된 계정으로 연결을 다시 요청해도 성공한다`() {
        val account = givenKakaoAccount(ownerId = 1L)
        given(userRepository.findActiveByIdForUpdate(1L)).willReturn(User(id = 1L))
        givenValidLogoutAccessToken()

        val response = authService.connect(1L, "access-token", "kakao", connectionRequest)

        assertEquals("kakao", response.provider)
        assertEquals(1L, account.userId)
        verify(jwtProvider, never()).createAccessToken(1L)
    }

    @Test
    fun `다른 SafeMedi 계정에 연결된 소셜 계정을 거절한다`() {
        val account = givenKakaoAccount(ownerId = 2L)
        given(userRepository.findActiveByIdForUpdate(1L)).willReturn(User(id = 1L))
        givenValidLogoutAccessToken()

        val error = assertThrows(BusinessException::class.java) {
            authService.connect(1L, "access-token", "kakao", connectionRequest)
        }

        assertEquals(ErrorCode.SOCIAL_ACCOUNT_ALREADY_CONNECTED, error.errorCode)
        assertEquals(2L, account.userId)
    }

    @Test
    fun `같은 공급자의 다른 소셜 계정은 추가할 수 없다`() {
        val account = givenKakaoAccount()
        given(userRepository.findActiveByIdForUpdate(1L)).willReturn(User(id = 1L))
        given(socialAccountRepository.existsByUserIdAndProvider(1L, SocialProvider.KAKAO)).willReturn(true)
        givenValidLogoutAccessToken()

        val error = assertThrows(BusinessException::class.java) {
            authService.connect(1L, "access-token", "kakao", connectionRequest)
        }

        assertEquals(ErrorCode.SOCIAL_PROVIDER_ALREADY_CONNECTED, error.errorCode)
        assertNull(account.userId)
    }

    @Test
    fun `인증 도중 교체된 세션으로는 소셜 계정을 연결할 수 없다`() {
        val account = givenKakaoAccount()
        given(userRepository.findActiveByIdForUpdate(1L)).willReturn(User(id = 1L))
        givenValidLogoutAccessToken()
        given(refreshTokenRepository.findActiveUserIdByAccessTokenId("access-id")).willReturn(null)

        val error = assertThrows(BusinessException::class.java) {
            authService.connect(1L, "access-token", "kakao", connectionRequest)
        }

        assertEquals(ErrorCode.INVALID_TOKEN, error.errorCode)
        assertNull(account.userId)
    }

    private fun givenKakaoAccount(ownerId: Long? = null): UserSocialAccount {
        val account = UserSocialAccount(SocialProvider.KAKAO, "4903042739")
        ownerId?.let(account::assignTo)
        given(socialAccountRepository.findOwnerId(SocialProvider.KAKAO, "4903042739")).willReturn(ownerId)
        given(socialAccountRepository.findByProviderAndProviderSubject(SocialProvider.KAKAO, "4903042739"))
            .willReturn(account)
        return account
    }

    @Test
    fun `reissue rotates access and refresh tokens`() {
        val user = User(
            id = 1L,
            socialId = "4903042739",
        )
        val refreshToken = "refresh-token"
        val storedRefreshToken = RefreshToken(
            user = user,
            tokenHash = TokenHash.of(refreshToken),
        )

        given(jwtProvider.parseToken(refreshToken)).willReturn(
            TokenParseResult.Success(1L, Instant.now().plusSeconds(60))
        )
        given(userRepository.findActiveByIdForUpdate(1L)).willReturn(user)
        given(refreshTokenRepository.findByUser_Id(1L)).willReturn(storedRefreshToken)
        given(jwtProvider.createAccessToken(1L)).willReturn("new-access-token")
        given(jwtProvider.createRefreshToken(1L)).willReturn("new-refresh-token")
        given(refreshTokenRepository.save(any(RefreshToken::class.java))).willReturn(storedRefreshToken)

        val response = authService.reissue(refreshToken)

        assertEquals("new-access-token", response.accessToken)
        assertEquals("new-refresh-token", response.refreshToken)
        assertEquals(TokenHash.of("new-refresh-token"), storedRefreshToken.tokenHash)
        verify(jwtProvider, times(1)).parseToken(refreshToken)
    }

    @Test
    fun `reissue throws INVALID_REFRESH_TOKEN when refresh token is malformed`() {
        val refreshToken = "refresh-token"
        given(jwtProvider.parseToken(refreshToken)).willReturn(TokenParseResult.Invalid)

        val exception = assertThrows(BusinessException::class.java) {
            authService.reissue(refreshToken)
        }

        assertEquals(ErrorCode.INVALID_REFRESH_TOKEN, exception.errorCode)
    }

    @Test
    fun `reissue throws EXPIRED_REFRESH_TOKEN when refresh token is expired`() {
        val refreshToken = "refresh-token"
        given(jwtProvider.parseToken(refreshToken)).willReturn(TokenParseResult.Expired)

        val exception = assertThrows(BusinessException::class.java) {
            authService.reissue(refreshToken)
        }

        assertEquals(ErrorCode.EXPIRED_REFRESH_TOKEN, exception.errorCode)
    }

    @Test
    fun `logout deactivates current user's active device token and discards tokens`() {
        val user = User(
            id = 1L,
            socialId = "4903042739",
        )
        val userDevice = UserDevice(
            id = 10L,
            user = user,
            deviceToken = "device-token",
            deviceType = "ANDROID",
            isActive = true,
        )

        given(userRepository.findActiveByIdForUpdate(1L)).willReturn(user)
        given(userDeviceRepository.findByDeviceToken("device-token")).willReturn(userDevice)
        val expiresAt = givenValidLogoutAccessToken()

        val response = authService.logout(
            userId = 1L,
            accessToken = "access-token",
            request = LogoutRequest(
                deviceToken = "device-token",
            ),
        )

        assertEquals("로그아웃이 성공적으로 진행되었습니다.", response.message)
        assertEquals(false, userDevice.isActive)
        verify(refreshTokenRepository).deleteByUserId(1L)
        verify(accessTokenBlacklistService).blacklist("access-token", expiresAt)
    }

    @Test
    fun `logout succeeds when the device token is already inactive`() {
        val user = User(
            id = 1L,
            socialId = "4903042739",
        )
        val userDevice = UserDevice(
            id = 10L,
            user = user,
            deviceToken = "device-token",
            deviceType = "ANDROID",
            isActive = false,
        )

        given(userRepository.findActiveByIdForUpdate(1L)).willReturn(user)
        given(userDeviceRepository.findByDeviceToken("device-token")).willReturn(userDevice)
        givenValidLogoutAccessToken()

        val response = authService.logout(
            userId = 1L,
            accessToken = "access-token",
            request = LogoutRequest(
                deviceToken = "device-token",
            ),
        )

        assertEquals("로그아웃이 성공적으로 진행되었습니다.", response.message)
        assertEquals(false, userDevice.isActive)
    }

    @Test
    fun `디바이스 토큰이 누락되거나 비어 있어도 다른 기기 변경 없이 로그아웃한다`() {
        given(userRepository.findActiveByIdForUpdate(1L))
            .willReturn(User(id = 1L, socialId = "4903042739"))
        val expiresAt = givenValidLogoutAccessToken()

        listOf(null, "", " ").forEach { token ->
            authService.logout(1L, "access-token", LogoutRequest(token))
        }

        org.mockito.Mockito.verifyNoInteractions(userDeviceRepository)
        verify(refreshTokenRepository, org.mockito.Mockito.times(3)).deleteByUserId(1L)
        verify(accessTokenBlacklistService, org.mockito.Mockito.times(3)).blacklist("access-token", expiresAt)
    }

    @Test
    fun `logout throws LOGOUT_DEVICE_TOKEN_TOO_LONG when device token exceeds length limit`() {
        val exception = assertThrows(BusinessException::class.java) {
            authService.logout(
                userId = 1L,
                accessToken = "access-token",
                request = LogoutRequest(
                    deviceToken = "a".repeat(513),
                ),
            )
        }

        assertEquals(ErrorCode.LOGOUT_DEVICE_TOKEN_TOO_LONG, exception.errorCode)
    }

    @Test
    fun `logout succeeds idempotently when device token does not exist`() {
        val user = User(
            id = 1L,
            socialId = "4903042739",
        )

        given(userRepository.findActiveByIdForUpdate(1L)).willReturn(user)
        given(userDeviceRepository.findByDeviceToken("device-token")).willReturn(null)
        given(userDeviceRepository.findFirstByUser_IdAndIsActiveTrueOrderByCreatedAtDesc(1L)).willReturn(null)
        val expiresAt = givenValidLogoutAccessToken()

        val response = authService.logout(
            userId = 1L,
            accessToken = "access-token",
            request = LogoutRequest(
                deviceToken = "device-token",
            ),
        )

        assertEquals("로그아웃이 성공적으로 진행되었습니다.", response.message)
        verify(refreshTokenRepository).deleteByUserId(1L)
        verify(accessTokenBlacklistService).blacklist("access-token", expiresAt)
    }

    @Test
    fun `등록되지 않은 토큰으로 로그아웃해도 다른 활성 기기를 비활성화하지 않는다`() {
        val user = User(
            id = 1L,
            socialId = "4903042739",
        )
        val otherActiveDevice = UserDevice(
            id = 20L,
            user = user,
            deviceToken = "rotated-device-token",
            deviceType = "ANDROID",
            isActive = true,
        )

        given(userRepository.findActiveByIdForUpdate(1L)).willReturn(user)
        given(userDeviceRepository.findByDeviceToken("stale-device-token")).willReturn(null)
        given(userDeviceRepository.findFirstByUser_IdAndIsActiveTrueOrderByCreatedAtDesc(1L))
            .willReturn(otherActiveDevice)
        givenValidLogoutAccessToken()

        val response = authService.logout(
            userId = 1L,
            accessToken = "access-token",
            request = LogoutRequest(
                deviceToken = "stale-device-token",
            ),
        )

        assertEquals("로그아웃이 성공적으로 진행되었습니다.", response.message)
        assertEquals(true, otherActiveDevice.isActive)
        verify(userDeviceRepository, org.mockito.Mockito.never())
            .findFirstByUser_IdAndIsActiveTrueOrderByCreatedAtDesc(1L)
    }

    @Test
    fun `logout throws INVALID_TOKEN when the access token fails identity validation`() {
        val user = User(
            id = 1L,
            socialId = "4903042739",
        )

        given(userRepository.findActiveByIdForUpdate(1L)).willReturn(user)
        given(jwtProvider.parseAccessToken("access-token")).willReturn(null)

        val exception = assertThrows(BusinessException::class.java) {
            authService.logout(
                userId = 1L,
                accessToken = "access-token",
                request = LogoutRequest(
                    deviceToken = "device-token",
                ),
            )
        }

        assertEquals(ErrorCode.INVALID_TOKEN, exception.errorCode)
    }

    @Test
    fun `logout succeeds without blacklisting when access token expires right before discard`() {
        val user = User(
            id = 1L,
            socialId = "4903042739",
        )
        val userDevice = UserDevice(
            id = 10L,
            user = user,
            deviceToken = "device-token",
            deviceType = "ANDROID",
            isActive = true,
        )

        given(userRepository.findActiveByIdForUpdate(1L)).willReturn(user)
        given(userDeviceRepository.findByDeviceToken("device-token")).willReturn(userDevice)
        given(jwtProvider.parseAccessToken("access-token")).willReturn(AccessTokenIdentity("access-id", 1L))
        given(accessTokenBlacklistService.contains("access-token")).willReturn(false)
        given(refreshTokenRepository.findActiveUserIdByAccessTokenId("access-id")).willReturn(1L)
        given(jwtProvider.getExpiration("access-token"))
            .willThrow(ExpiredJwtException(null, null, "expired"))

        val response = authService.logout(
            userId = 1L,
            accessToken = "access-token",
            request = LogoutRequest(
                deviceToken = "device-token",
            ),
        )

        assertEquals("로그아웃이 성공적으로 진행되었습니다.", response.message)
        assertEquals(false, userDevice.isActive)
        verify(refreshTokenRepository).deleteByUserId(1L)
        assertEquals(
            emptyList<String>(),
            mockingDetails(accessTokenBlacklistService).invocations
                .map { it.method.name }
                .filter { it == "blacklist" },
        )
    }

    @Test
    fun `logout throws LOGOUT_DEVICE_TOKEN_ACCESS_DENIED when token belongs to another user`() {
        val currentUser = User(
            id = 1L,
            socialId = "4903042739",
        )
        val otherUser = User(
            id = 2L,
            socialId = "other",
        )
        val userDevice = UserDevice(
            id = 10L,
            user = otherUser,
            deviceToken = "device-token",
            deviceType = "ANDROID",
            isActive = true,
        )

        given(userRepository.findActiveByIdForUpdate(1L)).willReturn(currentUser)
        given(userDeviceRepository.findByDeviceToken("device-token")).willReturn(userDevice)
        givenValidLogoutAccessToken()

        val exception = assertThrows(BusinessException::class.java) {
            authService.logout(
                userId = 1L,
                accessToken = "access-token",
                request = LogoutRequest(
                    deviceToken = "device-token",
                ),
            )
        }

        assertEquals(ErrorCode.LOGOUT_DEVICE_TOKEN_ACCESS_DENIED, exception.errorCode)
    }

    @Test
    fun `login reactivates withdrawn user and returns JWT tokens`() {
        val withdrawnUser = User(
            id = 1L,
            socialId = "4903042739",
            deletedAt = java.time.LocalDateTime.now(),
        )

        givenKakaoAccount(ownerId = 1L)
        given(userRepository.findByIdForUpdate(1L)).willReturn(withdrawnUser)
        given(jwtProvider.createAccessToken(1L)).willReturn("app-access-token")
        given(jwtProvider.createRefreshToken(1L)).willReturn("app-refresh-token")
        given(refreshTokenRepository.findByUser_Id(1L)).willReturn(null)
        given(refreshTokenRepository.save(any(RefreshToken::class.java))).willReturn(
            RefreshToken(
                user = withdrawnUser,
                tokenHash = "app-refresh-token",
            )
        )

        val response = authService.login(
            provider = "kakao",
            request = SocialLoginRequest(accessToken = "kakao-access-token"),
        )

        assertEquals("app-access-token", response.accessToken)
        assertEquals("app-refresh-token", response.refreshToken)
        assertNull(withdrawnUser.deletedAt)
        assertEquals(false, response.isTutorialCompleted)
        assertNull(withdrawnUser.nickname)
        verify(userRepository, never()).save(any(User::class.java))
    }
    @Test
    fun `파싱 이후 사용자 잠금 대기 중 만료된 리프레쉬는 회전하지 않는다`() {
        given(jwtProvider.parseToken("refresh-token")).willReturn(
            TokenParseResult.Success(1L, Instant.EPOCH)
        )
        given(userRepository.findActiveByIdForUpdate(1L)).willReturn(
            User(id = 1L, socialId = "4903042739")
        )

        val exception = assertThrows(BusinessException::class.java) { authService.reissue("refresh-token") }

        assertEquals(ErrorCode.EXPIRED_REFRESH_TOKEN, exception.errorCode)
        verify(refreshTokenRepository, never()).findByUser_Id(1L)
    }
}
