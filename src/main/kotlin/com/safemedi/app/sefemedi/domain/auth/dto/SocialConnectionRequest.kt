package com.safemedi.app.sefemedi.domain.auth.dto

data class SocialConnectionRequest(
    val existingProvider: String,
    val existingAccount: SocialLoginRequest,
    val targetAccount: SocialLoginRequest,
)
