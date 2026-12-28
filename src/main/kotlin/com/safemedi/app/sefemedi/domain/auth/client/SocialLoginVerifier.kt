package com.safemedi.app.sefemedi.domain.auth.client

import com.safemedi.app.sefemedi.domain.auth.dto.SocialLoginRequest
import com.safemedi.app.sefemedi.domain.user.entity.SocialProvider

interface SocialLoginVerifier {
    val provider: String
    val socialProvider: SocialProvider

    fun verify(request: SocialLoginRequest): VerifiedSocialLogin
}

class VerifiedSocialLogin(
    val socialId: String,
    val encryptedAppleRefreshToken: String? = null,
)
