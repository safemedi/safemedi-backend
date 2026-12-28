package com.safemedi.app.sefemedi.global.jwt

import com.safemedi.app.sefemedi.domain.auth.repository.RefreshTokenRepository
import com.safemedi.app.sefemedi.domain.auth.service.AccessTokenBlacklistService
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

@Component
class JwtAuthenticationFilter(

    private val jwtProvider: JwtProvider,
    private val refreshTokenRepository: RefreshTokenRepository,
    private val accessTokenBlacklistService: AccessTokenBlacklistService,
) : OncePerRequestFilter() {

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        val token = resolveToken(request)

        if (token != null && SecurityContextHolder.getContext().authentication == null) {
            val identity = jwtProvider.parseAccessToken(token)
            if (identity != null && !accessTokenBlacklistService.contains(token)) {
                val sessionUserId = refreshTokenRepository.findActiveUserIdByAccessTokenId(identity.tokenId)
                if (sessionUserId != null && (identity.userId == null || identity.userId == sessionUserId)) {
                    SecurityContextHolder.getContext().authentication =
                        UsernamePasswordAuthenticationToken(sessionUserId, null, emptyList())
                }
            }
        }

        filterChain.doFilter(
            request,
            response
        )
    }

    private fun resolveToken(
        request: HttpServletRequest
    ): String? {
        val authorization =
            request.getHeader("Authorization")

        if (
            authorization == null ||
            !authorization.startsWith("Bearer ")
        ) {
            return null
        }

        return authorization.substring(7)
    }
}
