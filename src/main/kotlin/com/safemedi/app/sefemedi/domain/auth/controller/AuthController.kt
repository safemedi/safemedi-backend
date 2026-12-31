package com.safemedi.app.sefemedi.domain.auth.controller

import com.safemedi.app.sefemedi.domain.auth.dto.LoginResponse
import com.safemedi.app.sefemedi.domain.auth.dto.LogoutRequest
import com.safemedi.app.sefemedi.domain.auth.dto.LogoutResponse
import com.safemedi.app.sefemedi.domain.auth.dto.SocialConnectionResponse
import com.safemedi.app.sefemedi.domain.auth.dto.SocialConnectionsResponse
import com.safemedi.app.sefemedi.domain.auth.dto.SocialConnectionRequest
import com.safemedi.app.sefemedi.domain.auth.dto.SocialLoginRequest
import com.safemedi.app.sefemedi.domain.auth.dto.TokenReissueRequest
import com.safemedi.app.sefemedi.domain.auth.dto.TokenResponse
import com.safemedi.app.sefemedi.domain.auth.service.AuthService
import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.error.ErrorCode
import com.safemedi.app.sefemedi.global.jwt.requireUserId
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/auth")
class AuthController(

    private val authService: AuthService
) {

    @PostMapping("/login/{provider}")
    fun login(
        @PathVariable provider: String,
        @RequestBody request: SocialLoginRequest
    ): LoginResponse {
        return authService.login(provider, request)
    }

    @GetMapping("/connections")
    fun getConnections(authentication: Authentication?): SocialConnectionsResponse {
        return authService.getConnections(authentication.requireUserId())
    }

    @PostMapping("/connections/{provider}")
    fun connect(
        authentication: Authentication?,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @PathVariable provider: String,
        @RequestBody request: SocialConnectionRequest,
    ): SocialConnectionResponse {
        return authService.connect(
            userId = authentication.requireUserId(),
            accessToken = requireBearerToken(authorization),
            provider = provider,
            request = request,
        )
    }

    @PostMapping("/reissue")
    fun reissue(
        @RequestBody request: TokenReissueRequest
    ): TokenResponse {
        val refreshToken = requireRefreshToken(request.refreshToken)
        return authService.reissue(
            refreshToken
        )
    }

    @PostMapping("/logout")
    fun logout(
        authentication: Authentication?,
        @RequestHeader("Authorization", required = false) authorization: String?,
        @RequestBody request: LogoutRequest,
    ): LogoutResponse {
        return authService.logout(
            userId = authentication.requireUserId(),
            accessToken = requireBearerToken(authorization),
            request = request,
        )
    }

    private fun requireBearerToken(
        authorization: String?,
    ): String {
        if (
            authorization == null ||
            !authorization.startsWith(BEARER_PREFIX)
        ) {
            throw BusinessException(ErrorCode.INVALID_TOKEN)
        }

        val token = authorization.substring(BEARER_PREFIX.length).trim()
        if (token.isBlank()) {
            throw BusinessException(ErrorCode.INVALID_TOKEN)
        }

        return token
    }

    private fun requireRefreshToken(
        refreshToken: String?,
    ): String {
        val normalizedRefreshToken = refreshToken?.trim()
        if (normalizedRefreshToken.isNullOrBlank()) {
            throw BusinessException(ErrorCode.REFRESH_TOKEN_REQUIRED)
        }

        return normalizedRefreshToken
    }

    private companion object {
        const val BEARER_PREFIX = "Bearer "
    }
}
