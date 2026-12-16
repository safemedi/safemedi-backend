package com.safemedi.app.sefemedi

import com.safemedi.app.sefemedi.domain.auth.entity.UsedRefreshToken
import com.safemedi.app.sefemedi.domain.auth.repository.UsedRefreshTokenRepository
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull

@Tag("mysql")
@ActiveProfiles("test")
@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:tc:mysql:8.4:///safemedi",
    "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
    "spring.flyway.enabled=true",
    "spring.flyway.validate-migration-naming=true",
    "spring.jpa.hibernate.ddl-auto=validate",
])
class MySqlIntegrationTest @Autowired constructor(
    private val flyway: Flyway,
    private val repository: UsedRefreshTokenRepository,
) {
    @Test
    fun `빈 MySQL에 전체 마이그레이션을 적용하고 검증한다`() {
        flyway.validate()
        assertEquals(0, flyway.info().pending().size)
    }

    @Test
    @Transactional
    fun `만료 시각을 포함해 사용한 토큰만 정리한다`() {
        val now = Instant.parse("2026-01-01T00:00:00Z")
        repository.saveAllAndFlush(listOf(
            UsedRefreshToken("expired", "session", now),
            UsedRefreshToken("active", "session", now.plusSeconds(1)),
        ))

        assertEquals(1, repository.deleteExpired(now))
        assertNull(repository.findUsed("expired"))
        assertEquals("session", repository.findUsed("active")?.sessionId)
    }
}
