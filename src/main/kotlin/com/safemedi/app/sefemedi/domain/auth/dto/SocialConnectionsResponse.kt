package com.safemedi.app.sefemedi.domain.auth.dto

data class SocialConnectionsResponse(
    val providers: List<String>,
)

data class SocialConnectionResponse(
    val provider: String,
)
