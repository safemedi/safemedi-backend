package com.safemedi.app.sefemedi.domain.auth.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDateTime

@Entity
@Table(name = "apple_token_revocation")
class AppleTokenRevocation(
    @Id
    @Column(name = "user_id")
    val userId: Long,
    encryptedToken: String,
    now: LocalDateTime,
) {
    @Column(name = "encrypted_token", columnDefinition = "TEXT")
    var encryptedToken: String? = encryptedToken
        private set

    @Column(name = "next_attempt_at")
    var nextAttemptAt: LocalDateTime? = now
        private set

    @Column(name = "completed_at")
    var completedAt: LocalDateTime? = null
        private set

    fun queue(token: String, now: LocalDateTime) {
        encryptedToken = token
        nextAttemptAt = now
        completedAt = null
    }

    fun retryAt(time: LocalDateTime) {
        nextAttemptAt = time
    }

    fun pauseForKeyRecovery() {
        nextAttemptAt = null
    }

    fun complete(now: LocalDateTime) {
        encryptedToken = null
        nextAttemptAt = null
        completedAt = now
    }
}
