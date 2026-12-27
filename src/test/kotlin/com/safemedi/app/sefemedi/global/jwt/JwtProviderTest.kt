package com.safemedi.app.sefemedi.global.jwt

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class JwtProviderTest {

    private val jwtProvider =
        JwtProvider(
            secretKey = "01234567890123456789012345678901",
        )

    @Test
    fun `access token and refresh token are validated by different token types`() {
        val accessToken =
            jwtProvider.createAccessToken(
                4903042739L,
            )
        val refreshToken =
            jwtProvider.createRefreshToken(
                4903042739L,
            )

        assertTrue(jwtProvider.validateAccessToken(accessToken))
        assertFalse(jwtProvider.validateRefreshToken(accessToken))
        assertTrue(jwtProvider.validateRefreshToken(refreshToken))
        assertFalse(jwtProvider.validateAccessToken(refreshToken))
        assertEquals(
            4903042739L,
            (jwtProvider.parseToken(refreshToken) as TokenParseResult.Success).userId,
        )
    }
    @Test
    fun `연속 발급하는 토큰은 모두 다르고 만료는 액세스 15분 리프레쉬 14일이다`() {
        val before = System.currentTimeMillis()
        val access = jwtProvider.createAccessToken(1L)
        val refresh = jwtProvider.createRefreshToken(1L)
        assertEquals(100, (1..100).map { jwtProvider.createRefreshToken(1L) }.toSet().size)
        assertEquals(100, (1..100).map { jwtProvider.createAccessToken(1L) }.toSet().size)
        val after = System.currentTimeMillis()
        assertTrue(jwtProvider.getExpiration(access).time in (before + 900_000 - 999)..(after + 900_000))
        assertTrue(jwtProvider.getExpiration(refresh).time in (before + 1_209_600_000 - 999)..(after + 1_209_600_000))
        assertTrue(!jwtProvider.getAccessTokenId(access).isNullOrBlank())
    }
}
