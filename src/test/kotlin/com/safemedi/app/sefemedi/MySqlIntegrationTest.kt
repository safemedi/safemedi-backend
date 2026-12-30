package com.safemedi.app.sefemedi

import com.safemedi.app.sefemedi.domain.auth.entity.UsedRefreshToken
import com.safemedi.app.sefemedi.domain.auth.repository.UsedRefreshTokenRepository
import com.safemedi.app.sefemedi.domain.auth.service.TestAuthService
import com.safemedi.app.sefemedi.domain.user.entity.SocialProvider
import com.safemedi.app.sefemedi.domain.user.repository.UserRepository
import com.safemedi.app.sefemedi.domain.user.service.UserService
import jakarta.persistence.EntityManager
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Tag("mysql")
@ActiveProfiles("test")
@SpringBootTest(properties = [
    "spring.datasource.url=jdbc:tc:mysql:8.4:///safemedi",
    "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
    "spring.flyway.enabled=true",
    "spring.flyway.validate-migration-naming=true",
    "spring.jpa.hibernate.ddl-auto=validate",
    "app.test-login.enabled=true",
])
class MySqlIntegrationTest @Autowired constructor(
    private val flyway: Flyway,
    private val repository: UsedRefreshTokenRepository,
    private val testAuthService: TestAuthService,
    private val userRepository: UserRepository,
    private val userService: UserService,
    private val entityManager: EntityManager,
) {
    @Test
    fun `빈 MySQL에 전체 마이그레이션을 적용하고 검증한다`() {
        flyway.validate()
        assertEquals(0, flyway.info().pending().size)
    }

    @Test
    @Transactional
    fun `신규 가입의 닉네임을 프로필에서 조회하고 중복 가입 시 유지한다`() {
        val socialId = "mysql-default-nickname-test"
        testAuthService.testLogin(socialId)

        val user = assertNotNull(userRepository.findBySocialProviderAndSocialId(SocialProvider.TEST, socialId))
        val userId = assertNotNull(user.id)
        val nickname = assertNotNull(userService.getMyProfile(userId).nickname)
        assertTrue(nickname.matches(Regex("[가-힣]{2,20}")))

        userRepository.insertSocialIdentityIfAbsent(
            socialProvider = SocialProvider.TEST.name,
            socialId = socialId,
            nickname = "기존과다른닉네임",
            now = LocalDateTime.now(),
        )
        entityManager.clear()
        testAuthService.testLogin(socialId)

        assertEquals(nickname, userService.getMyProfile(userId).nickname)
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
