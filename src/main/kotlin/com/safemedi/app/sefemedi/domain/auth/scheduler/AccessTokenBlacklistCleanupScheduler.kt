package com.safemedi.app.sefemedi.domain.auth.scheduler

import com.safemedi.app.sefemedi.domain.auth.repository.UsedRefreshTokenRepository
import com.safemedi.app.sefemedi.domain.auth.service.AccessTokenBlacklistService
import java.time.Clock
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class AccessTokenBlacklistCleanupScheduler(
    private val usedRefreshTokenRepository: UsedRefreshTokenRepository,
    private val clock: Clock,
    private val accessTokenBlacklistService: AccessTokenBlacklistService,
) {

    @Transactional
    @Scheduled(fixedDelay = 3_600_000)
    fun purgeExpiredEntries() {
        accessTokenBlacklistService.purgeExpiredEntries()
        usedRefreshTokenRepository.deleteExpired(clock.instant())
    }
}
