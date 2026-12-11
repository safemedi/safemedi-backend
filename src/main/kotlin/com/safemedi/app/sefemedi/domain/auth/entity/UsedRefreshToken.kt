package com.safemedi.app.sefemedi.domain.auth.entity

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(name = "used_refresh_token")
class UsedRefreshToken(
    @Id
    @Column(name = "token_hash", length = 64)
    val tokenHash: String,
    @Column(name = "session_id", nullable = false, length = 36)
    val sessionId: String,
    @Column(name = "expires_at", nullable = false)
    val expiresAt: Instant,
)
