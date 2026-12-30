package com.safemedi.app.sefemedi.domain.auth.service

import com.safemedi.app.sefemedi.domain.auth.dto.LoginResponse
import com.safemedi.app.sefemedi.domain.auth.entity.RefreshToken
import com.safemedi.app.sefemedi.domain.auth.repository.RefreshTokenRepository
import com.safemedi.app.sefemedi.domain.user.entity.SocialProvider
import com.safemedi.app.sefemedi.domain.user.entity.User
import com.safemedi.app.sefemedi.domain.user.repository.UserRepository
import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.error.ErrorCode
import com.safemedi.app.sefemedi.global.jwt.JwtProvider
import java.time.Clock
import java.time.LocalDateTime
import java.util.UUID
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
@ConditionalOnProperty(
    prefix = "app.test-login",
    name = ["enabled"],
    havingValue = "true",
)
class TestAuthService(

    private val jwtProvider: JwtProvider,
    private val userRepository: UserRepository,
    private val refreshTokenRepository: RefreshTokenRepository,
    private val clock: Clock,
) {

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun testLogin(
        socialId: String,
    ): LoginResponse {
        val normalizedSocialId = socialId.trim()
        if (normalizedSocialId.isBlank() || normalizedSocialId.length > 255) {
            throw BusinessException(ErrorCode.INVALID_REQUEST)
        }

        val existingUser = userRepository.findBySocialIdentityForUpdate(SocialProvider.TEST, normalizedSocialId)
            ?: userRepository.findBySocialIdentityForUpdate(SocialProvider.LEGACY, normalizedSocialId)
        if (existingUser == null) {
            userRepository.insertSocialIdentityIfAbsent(
                socialProvider = SocialProvider.TEST.name,
                socialId = normalizedSocialId,
                nickname = DefaultNicknameGenerator.generate(),
                now = LocalDateTime.now(clock),
            )
        }

        val user = existingUser ?: userRepository.findBySocialIdentityForUpdate(SocialProvider.TEST, normalizedSocialId)
            ?: throw BusinessException(ErrorCode.INTERNAL_SERVER_ERROR)
        if (user.deletedAt != null) {
            user.reactivate()
        }

        val userId = user.id ?: throw BusinessException(ErrorCode.INTERNAL_SERVER_ERROR)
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
    ) {
        val userId = user.id ?: throw BusinessException(ErrorCode.INTERNAL_SERVER_ERROR)
        val refreshToken = refreshTokenRepository.findByUser_Id(
            userId,
        )?.apply {
            this.tokenHash = TokenHash.of(token)
        } ?: RefreshToken(
            user = user,
            tokenHash = TokenHash.of(token),
        )

        refreshToken.sessionId = UUID.randomUUID().toString()
        refreshToken.accessTokenId = jwtProvider.getAccessTokenId(accessToken)
        refreshToken.revoked = false
        refreshTokenRepository.save(
            refreshToken,
        )
    }
}
