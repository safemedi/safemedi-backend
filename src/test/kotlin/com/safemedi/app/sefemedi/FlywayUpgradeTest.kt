package com.safemedi.app.sefemedi

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.testcontainers.mysql.MySQLContainer
import kotlin.test.assertEquals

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
}
