package com.safemedi.app.sefemedi.global.jwt

import com.safemedi.app.sefemedi.domain.auth.service.AccessTokenBlacklistService
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.security.Keys
import java.util.Date
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.springframework.security.core.context.SecurityContextHolder

class JwtAuthenticationFilterTest {

    private val jwtProvider = JwtProvider(secretKey = "01234567890123456789012345678901")
    private val accessTokenBlacklistService = mock(AccessTokenBlacklistService::class.java)
    private val refreshTokenRepository = mock(com.safemedi.app.sefemedi.domain.auth.repository.RefreshTokenRepository::class.java)
    private val filter = JwtAuthenticationFilter(jwtProvider, refreshTokenRepository, accessTokenBlacklistService)

    @AfterEach
    fun clearContext() {
        SecurityContextHolder.clearContext()
    }

    @Test
    fun `valid non-blacklisted access token authenticates the request`() {
        val accessToken = jwtProvider.createAccessToken(1L)
        val request = mock(HttpServletRequest::class.java)
        val response = mock(HttpServletResponse::class.java)
        val filterChain = mock(FilterChain::class.java)

        given(request.getHeader("Authorization")).willReturn("Bearer $accessToken")
        given(accessTokenBlacklistService.contains(accessToken)).willReturn(false)
        given(refreshTokenRepository.findActiveUserIdByAccessTokenId(jwtProvider.getAccessTokenId(accessToken)!!)).willReturn(1L)

        filter.doFilter(request, response, filterChain)

        assertEquals(
            1L,
            SecurityContextHolder.getContext().authentication?.principal,
        )
        verify(filterChain).doFilter(request, response)
    }

    @Test
    fun `refresh token does not authenticate the request`() {
        val refreshToken = jwtProvider.createRefreshToken(1L)
        val request = mock(HttpServletRequest::class.java)
        val response = mock(HttpServletResponse::class.java)
        val filterChain = mock(FilterChain::class.java)

        given(request.getHeader("Authorization")).willReturn("Bearer $refreshToken")

        filter.doFilter(request, response, filterChain)

        assertNull(SecurityContextHolder.getContext().authentication)
        verify(filterChain).doFilter(request, response)
    }

    @Test
    fun `blacklisted access token does not authenticate the request`() {
        val accessToken = jwtProvider.createAccessToken(1L)
        val request = mock(HttpServletRequest::class.java)
        val response = mock(HttpServletResponse::class.java)
        val filterChain = mock(FilterChain::class.java)

        given(request.getHeader("Authorization")).willReturn("Bearer $accessToken")
        given(accessTokenBlacklistService.contains(accessToken)).willReturn(true)

        filter.doFilter(request, response, filterChain)

        assertNull(SecurityContextHolder.getContext().authentication)
        verify(filterChain).doFilter(request, response)
    }

    @Test
    fun `기존 소셜 ID 토큰은 활성 세션의 내부 사용자 ID로 인증된다`() {
        val token = Jwts.builder().id("legacy-access-id").subject("google:123456")
            .claim("tokenType", "access").expiration(Date(System.currentTimeMillis() + 60_000))
            .signWith(Keys.hmacShaKeyFor("01234567890123456789012345678901:access".toByteArray())).compact()
        val request = mock(HttpServletRequest::class.java)
        val response = mock(HttpServletResponse::class.java)
        val chain = mock(FilterChain::class.java)
        given(request.getHeader("Authorization")).willReturn("Bearer $token")
        given(refreshTokenRepository.findActiveUserIdByAccessTokenId("legacy-access-id")).willReturn(31L)

        filter.doFilter(request, response, chain)

        assertEquals(31L, SecurityContextHolder.getContext().authentication?.principal)
        verify(chain).doFilter(request, response)
    }

    @Test
    fun `액세스 토큰의 내부 사용자 ID와 세션 사용자가 다르면 인증하지 않는다`() {
        val token = jwtProvider.createAccessToken(1L)
        val request = mock(HttpServletRequest::class.java)
        val response = mock(HttpServletResponse::class.java)
        val chain = mock(FilterChain::class.java)
        given(request.getHeader("Authorization")).willReturn("Bearer $token")
        given(refreshTokenRepository.findActiveUserIdByAccessTokenId(jwtProvider.getAccessTokenId(token)!!)).willReturn(2L)

        filter.doFilter(request, response, chain)

        assertNull(SecurityContextHolder.getContext().authentication)
        verify(chain).doFilter(request, response)
    }
    @Test
    fun `폐기되거나 교체된 액세스 토큰은 서명이 유효해도 인증하지 않는다`() {
        val token = jwtProvider.createAccessToken(1L)
        val request = mock(HttpServletRequest::class.java)
        val response = mock(HttpServletResponse::class.java)
        val chain = mock(FilterChain::class.java)
        given(request.getHeader("Authorization")).willReturn("Bearer $token")
        given(refreshTokenRepository.findActiveUserIdByAccessTokenId(jwtProvider.getAccessTokenId(token)!!)).willReturn(null)

        filter.doFilter(request, response, chain)

        assertNull(SecurityContextHolder.getContext().authentication)
        verify(chain).doFilter(request, response)
    }
}
