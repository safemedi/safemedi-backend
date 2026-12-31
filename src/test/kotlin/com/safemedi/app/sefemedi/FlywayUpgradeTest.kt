package com.safemedi.app.sefemedi

import com.safemedi.app.sefemedi.global.deployment.RollbackSchemaCheck
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.dao.DataIntegrityViolationException
import org.testcontainers.mysql.MySQLContainer
import java.sql.SQLException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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

            val base = config().target("21").load()
            base.migrate()
            val jdbc = JdbcTemplate(base.configuration.dataSource)
            fun canRestore(schema: String): Boolean =
                base.configuration.dataSource.connection.use { RollbackSchemaCheck.isCompatible(it, schema) }

            assertTrue(canRestore("legacy-v21"))
            assertFalse(canRestore("legacy-v25"))
            jdbc.execute("ALTER TABLE dur_pregnancy ADD COLUMN drug_code VARCHAR(50)")
            assertFalse(canRestore("legacy-v21"))
            jdbc.execute("ALTER TABLE dur_pregnancy DROP COLUMN drug_code")

            config().target("25").load().migrate()
            assertFalse(canRestore("legacy-v21"))
            assertTrue(canRestore("legacy-v25"))
            assertFalse(canRestore("provider-scoped-v1"))
            jdbc.execute("ALTER TABLE `user` MODIFY COLUMN social_provider ENUM('GOOGLE', 'KAKAO') NULL")
            assertFalse(canRestore("legacy-v25"))
            assertFalse(canRestore("provider-scoped-v1"))

            val previous = config().target("26").load()
            previous.migrate()
            assertFalse(canRestore("legacy-v25"))
            assertFalse(canRestore("provider-scoped-v1"))
            jdbc.update("INSERT INTO `user` (id, social_provider, social_id) VALUES (1, 'KAKAO', '123'), (2, 'GOOGLE', 'google:123'), (3, NULL, 'legacy-123')")
            jdbc.update("INSERT INTO refresh_token (user_id, token_hash, session_id, access_token_id) VALUES (2, 'old-hash', 'old-session', 'old-access')")

            config().target("27").load().migrate()
            assertFalse(canRestore("legacy-v25"))
            assertTrue(canRestore("provider-scoped-v1"))
            assertEquals(listOf("KAKAO:123", "GOOGLE:123", "LEGACY:legacy-123"), jdbc.queryForList(
                "SELECT CONCAT(social_provider, ':', social_id) FROM `user` ORDER BY id", String::class.java,
            ))
            assertEquals(2L, jdbc.queryForObject("SELECT user_id FROM refresh_token WHERE token_hash = 'old-hash'", Long::class.java))
            assertFailsWith<DataIntegrityViolationException> {
                jdbc.update("INSERT INTO `user` (social_provider, social_id) VALUES ('GOOGLE', '123')")
            }

            val apple = config().target("28").load()
            apple.migrate()
            apple.validate()
            assertFalse(canRestore("provider-scoped-v1"))
            assertTrue(canRestore("provider-scoped-v2"))
            jdbc.update("INSERT INTO `user` (social_provider, social_id, apple_refresh_token) VALUES ('APPLE', '123', 'encrypted')")
            assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM `user` WHERE social_id = '123'", Int::class.java))
            assertEquals("encrypted", jdbc.queryForObject(
                "SELECT apple_refresh_token FROM `user` WHERE social_provider = 'APPLE'", String::class.java,
            ))
            assertEquals(2L, jdbc.queryForObject("SELECT user_id FROM refresh_token WHERE token_hash = 'old-hash'", Long::class.java))
            config().target("29").load().migrate()
            assertFalse(canRestore("provider-scoped-v2"))
            assertTrue(canRestore("provider-scoped-v3"))
            assertFalse(canRestore("provider-scoped-v4"))
            val appleUserId = jdbc.queryForObject("SELECT id FROM `user` WHERE social_provider = 'APPLE'", Long::class.java)
            jdbc.update(
                "INSERT INTO apple_token_revocation (user_id, encrypted_token, next_attempt_at) VALUES (?, 'encrypted', NOW(6))",
                appleUserId,
            )
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM apple_token_revocation", Int::class.java))

            val appleRecovery = config().target("30").load()
            appleRecovery.migrate()
            appleRecovery.validate()
            assertFalse(canRestore("provider-scoped-v3"))
            assertTrue(canRestore("provider-scoped-v4"))
            assertEquals(1, jdbc.update("UPDATE apple_token_revocation SET next_attempt_at = NULL WHERE user_id = ?", appleUserId))
            assertEquals("encrypted", jdbc.queryForObject(
                "SELECT encrypted_token FROM apple_token_revocation WHERE user_id = ?", String::class.java, appleUserId,
            ))
            val checkViolation = assertFailsWith<SQLException> {
                appleRecovery.configuration.dataSource.connection.use { connection ->
                    connection.prepareStatement(
                        "UPDATE apple_token_revocation SET encrypted_token = NULL WHERE user_id = ?",
                    ).use { statement ->
                        statement.setLong(1, requireNotNull(appleUserId))
                        statement.executeUpdate()
                    }
                }
            }
            assertEquals(3819, checkViolation.errorCode)
            assertEquals(1, jdbc.update(
                """UPDATE apple_token_revocation SET encrypted_token = NULL, completed_at = UTC_TIMESTAMP(6) WHERE user_id = ?""",
                appleUserId,
            ))

            jdbc.update(
                """
                INSERT INTO `user` (id, social_provider, social_id, deleted_at)
                VALUES (100, 'LEGACY', '123', NULL),
                       (101, 'KAKAO', 'withdrawn', '2026-01-01 00:00:00'),
                       (102, 'TEST', 'fixture', NULL)
                """,
            )

            val socialAccounts = config().target("31").load()
            socialAccounts.migrate()
            socialAccounts.validate()
            assertFalse(canRestore("provider-scoped-v4"))
            assertTrue(canRestore("provider-scoped-v5"))
            val owners = jdbc.query("SELECT provider, provider_subject, user_id FROM user_social_account") { row, _ ->
                (row.getString("provider") to row.getString("provider_subject")) to row.getLong("user_id")
            }.toMap()
            assertEquals(
                mapOf(
                    ("KAKAO" to "123") to 1L,
                    ("GOOGLE" to "123") to 2L,
                    ("KAKAO" to "legacy-123") to 3L,
                    ("APPLE" to "123") to appleUserId,
                    ("KAKAO" to "withdrawn") to 101L,
                ),
                owners,
            )
            assertEquals("encrypted", jdbc.queryForObject(
                "SELECT apple_refresh_token FROM `user` WHERE id = ?", String::class.java, appleUserId,
            ))
            assertFailsWith<DataIntegrityViolationException> {
                jdbc.update("INSERT INTO user_social_account (provider, provider_subject, user_id) VALUES ('KAKAO', 'different', 1)")
            }

            jdbc.update(
                """
                INSERT INTO `user` (id, social_provider, social_id, deleted_at)
                VALUES (103, 'GOOGLE', 'withdrawn-google', '2026-01-01 00:00:00')
                """,
            )
            jdbc.update(
                """
                INSERT INTO user_social_account (provider, provider_subject, user_id)
                VALUES ('GOOGLE', 'withdrawn-google', 103),
                       ('GOOGLE', 'withdrawn-kakao-google', 101)
                """,
            )
            val googleWithdrawal = config().load()
            googleWithdrawal.migrate()
            googleWithdrawal.validate()
            assertTrue(canRestore("provider-scoped-v5"))
            assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM `user` WHERE id = 103 AND deleted_at IS NOT NULL AND social_id IS NULL",
                Int::class.java,
            ))
            val ownersAfterCleanup = jdbc.query("SELECT provider, provider_subject, user_id FROM user_social_account") { row, _ ->
                (row.getString("provider") to row.getString("provider_subject")) to row.getLong("user_id")
            }.toMap()
            assertEquals(owners, ownersAfterCleanup)
        }
    }
}
