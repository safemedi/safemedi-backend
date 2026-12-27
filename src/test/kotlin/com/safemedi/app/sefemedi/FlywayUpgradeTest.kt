package com.safemedi.app.sefemedi

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.dao.DataIntegrityViolationException
import org.testcontainers.mysql.MySQLContainer
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@Tag("mysql")
class FlywayUpgradeTest {
    @Test
    fun `V23에서 업그레이드하면 기존 세션이 폐기되고 재실행 시 변경이 없다`() {
        MySQLContainer("mysql:8.4").use { mysql ->
            mysql.start()
            fun config() = Flyway.configure()
                .dataSource(mysql.jdbcUrl, mysql.username, mysql.password)
                .validateMigrationNaming(true)

            val previous = config().target("23").load()
            previous.migrate()
            val jdbc = JdbcTemplate(previous.configuration.dataSource)
            jdbc.update("INSERT INTO `user` (id, nickname) VALUES (1, 'test')")
            jdbc.update("INSERT INTO refresh_token (user_id, token) VALUES (1, 'legacy')")

            val latest = config().load()
            latest.migrate()
            latest.validate()
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM refresh_token", Int::class.java))
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM `user` WHERE id = 1", Int::class.java))
            assertEquals(0, latest.migrate().migrationsExecuted)
        }
    }

    @Test
    fun `V26에서 전환하면 Google 원본 ID와 기존 계정을 보존하고 공급자별 중복을 제한한다`() {
        MySQLContainer("mysql:8.4").use { mysql ->
            mysql.start()
            fun config() = Flyway.configure()
                .dataSource(mysql.jdbcUrl, mysql.username, mysql.password)
                .validateMigrationNaming(true)

            val previous = config().target("26").load()
            previous.migrate()
            val jdbc = JdbcTemplate(previous.configuration.dataSource)
            jdbc.update("INSERT INTO `user` (id, social_provider, social_id) VALUES (1, 'KAKAO', '123'), (2, 'GOOGLE', 'google:123'), (3, NULL, 'legacy-123')")
            jdbc.update("INSERT INTO refresh_token (user_id, token_hash, session_id, access_token_id) VALUES (2, 'old-hash', 'old-session', 'old-access')")

            val latest = config().load()
            latest.migrate()
            latest.validate()
            assertEquals(listOf("KAKAO:123", "GOOGLE:123", "LEGACY:legacy-123"), jdbc.queryForList(
                "SELECT CONCAT(social_provider, ':', social_id) FROM `user` ORDER BY id", String::class.java,
            ))
            assertEquals(2L, jdbc.queryForObject("SELECT user_id FROM refresh_token WHERE token_hash = 'old-hash'", Long::class.java))
            assertFailsWith<DataIntegrityViolationException> {
                jdbc.update("INSERT INTO `user` (social_provider, social_id) VALUES ('GOOGLE', '123')")
            }
        }
    }
}
