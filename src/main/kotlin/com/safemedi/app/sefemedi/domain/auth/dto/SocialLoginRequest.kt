package com.safemedi.app.sefemedi.domain.auth.dto

data class SocialLoginRequest(
    val accessToken: String? = null,
    val idToken: String? = null,
)
