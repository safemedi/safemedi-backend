package com.safemedi.app.sefemedi.domain.auth.service

import com.safemedi.app.sefemedi.domain.auth.client.AppleSignInClient
import com.safemedi.app.sefemedi.domain.auth.client.AppleTokenDecryptionException
import com.safemedi.app.sefemedi.domain.auth.entity.AppleTokenRevocation
import com.safemedi.app.sefemedi.domain.auth.repository.AppleTokenRevocationRepository
import com.safemedi.app.sefemedi.global.error.BusinessException
import com.safemedi.app.sefemedi.global.error.ErrorCode
import org.slf4j.LoggerFactory
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

@Service
class AppleTokenRevocationService(
    private val repository: AppleTokenRevocationRepository,
    private val appleSignInClient: AppleSignInClient,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun enqueue(userId: Long, encryptedToken: String) {
        val now = now()
        val existing = repository.findForUpdate(userId)
        if (existing == null) {
            repository.save(AppleTokenRevocation(userId, encryptedToken, now))
        } else {
            existing.queue(encryptedToken, now)
        }
    }

    @Transactional(readOnly = true, propagation = Propagation.MANDATORY)
    fun requireLoginAllowed(userId: Long, loginStartedAt: Instant) {
        val revocation = repository.findById(userId).orElse(null) ?: return
        val completedAt = revocation.completedAt
        if (completedAt == null) {
            throw BusinessException(ErrorCode.APPLE_REVOCATION_PENDING)
        }
        if (!loginStartedAt.isAfter(completedAt.toInstant(ZoneOffset.UTC))) {
            throw BusinessException(ErrorCode.INVALID_TOKEN)
        }
    }

    fun processDueRevocations() {
        val ids = repository.findDueIds(now(), PageRequest.of(0, BATCH_SIZE))
        ids.forEach { userId ->
            transactionTemplate.executeWithoutResult {
                val revocation = repository.findForUpdate(userId) ?: return@executeWithoutResult
                val nextAttemptAt = revocation.nextAttemptAt ?: return@executeWithoutResult
                if (nextAttemptAt.isAfter(now())) return@executeWithoutResult
                val token = checkNotNull(revocation.encryptedToken)
                try {
                    appleSignInClient.revoke(token)
                    revocation.complete(now())
                } catch (_: AppleTokenDecryptionException) {
                    revocation.pauseForKeyRecovery()
                    log.error("Apple 폐기 토큰을 복호화할 수 없습니다. 암호화 키를 확인하고 복구 대기 작업을 다시 등록하세요.")
                } catch (_: BusinessException) {
                    revocation.retryAt(now().plusMinutes(RETRY_DELAY_MINUTES))
                    log.warn("Apple 토큰 폐기 실패. 폐기 작업을 다시 시도합니다.")
                }
            }
        }
    }

    private fun now(): LocalDateTime = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)

    private companion object {
        val log = LoggerFactory.getLogger(AppleTokenRevocationService::class.java)
        const val BATCH_SIZE = 5
        const val RETRY_DELAY_MINUTES = 5L
    }
}
