package com.safemedi.app.sefemedi.domain.auth.service

import com.safemedi.app.sefemedi.domain.auth.client.SocialLoginVerifier
import com.safemedi.app.sefemedi.domain.auth.client.VerifiedSocialLogin
import com.safemedi.app.sefemedi.domain.auth.dto.LoginResponse
import com.safemedi.app.sefemedi.domain.auth.dto.LogoutRequest
import com.safemedi.app.sefemedi.domain.auth.dto.LogoutResponse
import com.safemedi.app.sefemedi.domain.auth.dto.SocialLoginRequest
import com.safemedi.app.sefemedi.domain.auth.dto.TokenResponse
import com.safemedi.app.sefemedi.domain.auth.entity.RefreshToken
import com.safemedi.app.sefemedi.domain.auth.entity.UsedRefreshToken
import com.safemedi.app.sefemedi.domain.auth.repository.RefreshTokenRepository
import com.safemedi.app.sefemedi.domain.auth.repository.UsedRefreshTokenRepository
import com.safemedi.app.sefemedi.domain.user.entity.SocialProvider
import com.safemedi.app.sefemedi.domain.user.entity.User
import com.safemedi.app.sefemedi.domain.user.repository.UserDeviceRepository
import com.safemedi.app.sefemedi.domain.user.repository.UserRepository
import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.error.ErrorCode
import com.safemedi.app.sefemedi.global.jwt.JwtProvider
import com.safemedi.app.sefemedi.global.jwt.TokenParseResult
import io.jsonwebtoken.ExpiredJwtException
import io.jsonwebtoken.JwtException
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.util.Locale
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
class AuthService(

    private val usedRefreshTokenRepository: UsedRefreshTokenRepository,
    private val jwtProvider: JwtProvider,
    private val clock: Clock,
    private val userRepository: UserRepository,
    private val refreshTokenRepository: RefreshTokenRepository,
    private val accessTokenBlacklistService: AccessTokenBlacklistService,
    private val socialLoginVerifiers: List<SocialLoginVerifier>,
    private val userDeviceRepository: UserDeviceRepository,
    private val appleTokenRevocationService: AppleTokenRevocationService,
) {

    private val log = LoggerFactory.getLogger(AuthService::class.java)

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun login(
        provider: String,
        request: SocialLoginRequest,
    ): LoginResponse {
        val providerName = provider.trim().lowercase(Locale.ROOT)
        val verifier = socialLoginVerifiers.singleOrNull { it.provider == providerName }
            ?: throw BusinessException(ErrorCode.UNSUPPORTED_SOCIAL_LOGIN_PROVIDER)
        val startedAt = clock.instant()
        val verifiedLogin = verifier.verify(request)
        return issueLoginTokens(verifiedLogin, verifier.socialProvider, startedAt)
    }

    @Transactional(
        isolation = Isolation.READ_COMMITTED,
        noRollbackFor = [RefreshTokenReuseException::class],
    )
    fun reissue(
        refreshToken: String
    ): TokenResponse {
        val parsedToken =
            when (val parseResult = jwtProvider.parseToken(refreshToken)) {
                is TokenParseResult.Success -> parseResult
                TokenParseResult.Expired -> throw BusinessException(ErrorCode.EXPIRED_REFRESH_TOKEN)
                TokenParseResult.Invalid -> throw BusinessException(ErrorCode.INVALID_REFRESH_TOKEN)
            }

        val tokenHash = TokenHash.of(refreshToken)
        val userId = parsedToken.userId ?: findLegacyRefreshUserId(tokenHash)
        val user = userRepository.findActiveByIdForUpdate(userId)
            ?: throw BusinessException(ErrorCode.INVALID_REFRESH_TOKEN)
        if (!parsedToken.expiresAt.isAfter(clock.instant())) {
            throw BusinessException(ErrorCode.EXPIRED_REFRESH_TOKEN)
        }
        val savedRefreshToken =
            refreshTokenRepository.findByUser_Id(
                userId,
            )
                ?: throw BusinessException(ErrorCode.INVALID_REFRESH_TOKEN)

        val usedToken = usedRefreshTokenRepository.findUsed(tokenHash)
        if (usedToken != null) {
            if (usedToken.sessionId == savedRefreshToken.sessionId) {
                savedRefreshToken.revoked = true
                refreshTokenRepository.saveAndFlush(savedRefreshToken)
            }
            throw RefreshTokenReuseException()
        }
        if (savedRefreshToken.revoked || savedRefreshToken.tokenHash != tokenHash) {
            throw BusinessException(ErrorCode.INVALID_REFRESH_TOKEN)
        }

        val accessToken =
            jwtProvider.createAccessToken(userId)

        usedRefreshTokenRepository.save(
            UsedRefreshToken(
                tokenHash = tokenHash,
                sessionId = savedRefreshToken.sessionId,
                expiresAt = parsedToken.expiresAt,
            )
        )

        val newRefreshToken =
            jwtProvider.createRefreshToken(userId)

        saveRefreshToken(
            user = user,
            token = newRefreshToken,
            accessToken = accessToken,
            newSession = false,
        )

        return TokenResponse(
            accessToken = accessToken,
            refreshToken = newRefreshToken
        )
    }

    private fun findLegacyRefreshUserId(tokenHash: String): Long {
        // 기존 토큰은 공급자 ID 대신 저장된 토큰 해시와 세션으로 사용자를 식별한다.
        refreshTokenRepository.findUserIdByTokenHash(tokenHash)?.let { return it }
        val usedToken = usedRefreshTokenRepository.findUsed(tokenHash)
            ?: throw BusinessException(ErrorCode.INVALID_REFRESH_TOKEN)
        return refreshTokenRepository.findUserIdBySessionId(usedToken.sessionId)
            ?: throw RefreshTokenReuseException()
    }

    @Transactional
    fun logout(
        userId: Long,
        accessToken: String,
        request: LogoutRequest,
    ): LogoutResponse {
        val deviceToken = validateLogoutDeviceToken(request.deviceToken)
        userRepository.findActiveByIdForUpdate(userId) ?: throw BusinessException(ErrorCode.INVALID_TOKEN)
        validateLogoutAccessToken(
            userId = userId,
            accessToken = accessToken,
        )

        val userDevice = deviceToken?.let(userDeviceRepository::findByDeviceToken)
        if (userDevice != null) {
            if (userDevice.user.id != userId) {
                throw BusinessException(ErrorCode.LOGOUT_DEVICE_TOKEN_ACCESS_DENIED)
            }
            userDevice.deactivate()
        }

        refreshTokenRepository.deleteByUserId(userId)
        discardAccessToken(accessToken)

        return LogoutResponse()
    }

    private fun issueLoginTokens(
        login: VerifiedSocialLogin,
        socialProvider: SocialProvider,
        startedAt: Instant,
    ): LoginResponse {
        val user = findOrCreateUserBySocialId(login.socialId, socialProvider)
        val userId = requireUserId(user)
        if (socialProvider == SocialProvider.APPLE) {
            appleTokenRevocationService.requireLoginAllowed(userId, startedAt)
        }
        if (user.deletedAt != null) user.reactivate()
        login.encryptedAppleRefreshToken?.let(user::saveAppleRefreshToken)
        val accessToken = jwtProvider.createAccessToken(userId)
        val refreshToken = jwtProvider.createRefreshToken(userId)

        saveRefreshToken(
            user = user,
            token = refreshToken,
            accessToken = accessToken,
        )

        return LoginResponse(
            accessToken = accessToken,
            refreshToken = refreshToken,
            isTutorialCompleted = user.isTutorialCompleted,
        )
    }

    private fun saveRefreshToken(
        user: User,
        token: String,
        accessToken: String,
        newSession: Boolean = true,
    ) {
        val userId =
            requireUserId(
                user,
            )

        val refreshToken =
            refreshTokenRepository.findByUser_Id(
                userId,
            )?.apply {
                this.tokenHash = TokenHash.of(token)
            } ?: RefreshToken(
                user = user,
                tokenHash = TokenHash.of(token)
            )

        if (newSession) refreshToken.sessionId = UUID.randomUUID().toString()
        refreshToken.accessTokenId = jwtProvider.getAccessTokenId(accessToken)
        refreshToken.revoked = false
        refreshTokenRepository.save(
            refreshToken
        )
    }

    private fun findOrCreateUserBySocialId(
        socialId: String,
        socialProvider: SocialProvider,
    ): User {
        val existingUser = userRepository.findBySocialIdentityForUpdate(socialProvider, socialId)
            ?: if (socialProvider == SocialProvider.KAKAO) {
                userRepository.findBySocialIdentityForUpdate(SocialProvider.LEGACY, socialId)
            } else null

        if (existingUser == null) {
            userRepository.insertSocialIdentityIfAbsent(
                socialProvider = socialProvider.name,
                socialId = socialId,
                nickname = DefaultNicknameGenerator.generate(),
                now = LocalDateTime.now(clock),
            )
        }

        val user = existingUser ?: userRepository.findBySocialIdentityForUpdate(socialProvider, socialId)
            ?: throw BusinessException(ErrorCode.INTERNAL_SERVER_ERROR)
        user.recordSocialProvider(socialProvider)
        return user
    }

    private fun requireUserId(
        user: User
    ): Long {
        return user.id ?: throw BusinessException(ErrorCode.INVALID_TOKEN)
    }

    private fun validateLogoutDeviceToken(
        deviceToken: String?,
    ): String? {
        val trimmedToken = deviceToken?.trim()
        if (trimmedToken.isNullOrBlank()) {
            return null
        }
        if (trimmedToken.length > MAX_DEVICE_TOKEN_LENGTH) {
            throw BusinessException(ErrorCode.LOGOUT_DEVICE_TOKEN_TOO_LONG)
        }

        return trimmedToken
    }

    private fun validateLogoutAccessToken(
        userId: Long,
        accessToken: String,
    ) {
        val identity = jwtProvider.parseAccessToken(accessToken) ?: throw BusinessException(ErrorCode.INVALID_TOKEN)
        if ((identity.userId != null && identity.userId != userId) ||
            refreshTokenRepository.findActiveUserIdByAccessTokenId(identity.tokenId) != userId ||
            accessTokenBlacklistService.contains(accessToken)
        ) {
            throw BusinessException(ErrorCode.INVALID_TOKEN)
        }
    }

    private fun discardAccessToken(
        accessToken: String,
    ) {
        val expiresAt = try {
            jwtProvider.getExpiration(accessToken)
        } catch (_: ExpiredJwtException) {
            // 검증과 폐기 사이의 타이밍 차이로 토큰이 막 만료된 경우, 어차피 재사용 불가능하므로 블랙리스트 등록 없이 로그아웃을 정상 종료한다.
            return
        } catch (e: JwtException) {
            // 검증을 통과한 직후라 정상 흐름에서는 발생하지 않아야 하지만, 발생 시 원인 파악을 위해 남긴다.
            log.warn("accessToken 만료 시각 파싱 실패로 블랙리스트 등록을 건너뜀", e)
            return
        }

        accessTokenBlacklistService.blacklist(
            token = accessToken,
            expiresAt = expiresAt.toInstant(),
        )
    }

    private companion object {
        const val MAX_DEVICE_TOKEN_LENGTH = 512
    }
}
