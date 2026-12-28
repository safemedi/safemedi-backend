package com.safemedi.app.sefemedi.domain.auth.scheduler

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

@Configuration(proxyBeanMethods = false)
class AppleTokenRevocationSchedulingConfig {
    @Bean(defaultCandidate = false)
    fun appleRevocationTaskScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        setPoolSize(1)
        setThreadNamePrefix("apple-revocation-")
    }
}
