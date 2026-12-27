package com.safemedi.app.sefemedi.global.jwt

import io.jsonwebtoken.Claims
import io.jsonwebtoken.JwtException
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.ExpiredJwtException
import io.jsonwebtoken.security.Keys
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.util.*

sealed interface TokenParseResult {
    data class Success(
        val userId: Long?,
        val expiresAt: java.time.Instant,
    ) : TokenParseResult

    object Expired : TokenParseResult

    object Invalid : TokenParseResult
}

data class AccessTokenIdentity(
    val tokenId: String,
    val userId: Long?,
)

@Component
class JwtProvider(

    @param:Value("\${jwt.secret}")
    private val secretKey: String
) {

    private val accessKey =
        Keys.hmacShaKeyFor(
            "$secretKey:access".toByteArray()
        )

    private val refreshKey =
        Keys.hmacShaKeyFor(
            "$secretKey:refresh".toByteArray()
        )

    private val accessTokenExpirationMillis =
        1000L * 60 * 15

    private val refreshTokenExpirationMillis =
        1000L * 60 * 60 * 24 * 14

    fun createAccessToken(
        userId: Long
    ): String {
        return createToken(
            userId,
            accessTokenExpirationMillis,
            TokenType.ACCESS
        )
    }

    fun createRefreshToken(
        userId: Long
    ): String {
        return createToken(
            userId,
            refreshTokenExpirationMillis,
            TokenType.REFRESH
        )
    }

    fun parseToken(
        token: String
    ): TokenParseResult {
        return try {
            val claims =
                getClaims(
                    token = token,
                    tokenType = TokenType.REFRESH
                )

            if (claims[TOKEN_TYPE_CLAIM] != TokenType.REFRESH.value) {
                return TokenParseResult.Invalid
            }

            TokenParseResult.Success(
                userId = claims.readUserId(),
                expiresAt = claims.expiration.toInstant(),
            )
        } catch (_: ExpiredJwtException) {
            TokenParseResult.Expired
        } catch (_: JwtException) {
            TokenParseResult.Invalid
        } catch (_: IllegalArgumentException) {
            TokenParseResult.Invalid
        }
    }

    fun parseAccessToken(token: String): AccessTokenIdentity? {
        return try {
            val claims = getClaims(token, TokenType.ACCESS)
            if (claims[TOKEN_TYPE_CLAIM] != TokenType.ACCESS.value) {
                return null
            }
            val tokenId = claims.id?.takeIf(String::isNotBlank) ?: return null
            AccessTokenIdentity(tokenId, claims.readUserId())
        } catch (_: JwtException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun Claims.readUserId(): Long? {
        val subject = subject?.takeIf(String::isNotBlank) ?: throw JwtException("Missing token subject")
        return when (this[SUBJECT_TYPE_CLAIM]) {
            null -> null
            USER_ID_SUBJECT -> subject.toLongOrNull()?.takeIf { it > 0 } ?: throw JwtException("Invalid user ID")
            else -> throw JwtException("Invalid token subject type")
        }
    }

    fun getAccessTokenId(token: String): String? =
        getClaims(token, TokenType.ACCESS).id

    fun getExpiration(
        token: String
    ): Date {
        return getClaimsFromAnyToken(token).expiration
    }

    fun validateAccessToken(
        token: String
    ): Boolean {
        return validateToken(
            token = token,
            tokenType = TokenType.ACCESS
        )
    }

    fun validateRefreshToken(
        token: String
    ): Boolean {
        return validateToken(
            token = token,
            tokenType = TokenType.REFRESH
        )
    }

    private fun validateToken(
        token: String,
        tokenType: TokenType
    ): Boolean {
        return try {
            val claims =
                getClaims(
                    token = token,
                    tokenType = tokenType
                )

            claims[TOKEN_TYPE_CLAIM] == tokenType.value
        } catch (_: JwtException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun createToken(
        userId: Long,
        expirationMillis: Long,
        tokenType: TokenType
    ): String {
        val now = Date()

        val expiredDate =
            Date(
                now.time + expirationMillis
            )

        return Jwts.builder()
            .id(UUID.randomUUID().toString())
            .subject(userId.toString())
            .claim(SUBJECT_TYPE_CLAIM, USER_ID_SUBJECT)
            .claim(TOKEN_TYPE_CLAIM, tokenType.value)
            .issuedAt(now)
            .expiration(expiredDate)
            .signWith(tokenType.signingKey())
            .compact()
    }

    private fun getClaims(
        token: String,
        tokenType: TokenType
    ): Claims {
        return Jwts.parser()
            .verifyWith(tokenType.signingKey())
            .build()
            .parseSignedClaims(token)
            .payload
    }

    private fun getClaimsFromAnyToken(
        token: String
    ): Claims {
        return TokenType.entries.firstNotNullOfOrNull { tokenType ->
            runCatching {
                getClaims(
                    token = token,
                    tokenType = tokenType
                )
            }.getOrNull()
        } ?: throw JwtException("Invalid token")
    }

    private fun TokenType.signingKey() =
        when (this) {
            TokenType.ACCESS -> accessKey
            TokenType.REFRESH -> refreshKey
        }

    private enum class TokenType(
        val value: String
    ) {
        ACCESS("access"),
        REFRESH("refresh")
    }

    private companion object {
        const val TOKEN_TYPE_CLAIM = "tokenType"
        const val SUBJECT_TYPE_CLAIM = "subjectType"
        const val USER_ID_SUBJECT = "userId"
    }
}
