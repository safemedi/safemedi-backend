package com.safemedi.app.sefemedi.domain.auth.scheduler

import com.safemedi.app.sefemedi.domain.auth.client.AppleSignInClient
import com.safemedi.app.sefemedi.domain.auth.service.AppleTokenRevocationService
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class AppleTokenRevocationScheduler(
    private val appleSignInClient: AppleSignInClient,
    private val revocationService: AppleTokenRevocationService,
) {
    @Scheduled(initialDelay = 5_000, fixedDelay = 5_000, scheduler = "appleRevocationTaskScheduler")
    fun processDueRevocations() {
        if (appleSignInClient.isConfigured()) revocationService.processDueRevocations()
    }
}
