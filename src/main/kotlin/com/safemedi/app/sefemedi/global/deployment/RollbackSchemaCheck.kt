package com.safemedi.app.sefemedi.global.deployment

import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.util.Properties

internal object RollbackSchemaCheck {
    fun check(expectedSchema: String?): Boolean {
        val url = System.getenv("DB_URL") ?: return false
        val properties = Properties().apply {
            setProperty("user", System.getenv("DB_USERNAME") ?: return false)
            setProperty("password", System.getenv("DB_PASSWORD") ?: return false)
            setProperty("connectTimeout", "5000")
            setProperty("socketTimeout", "10000")
        }
        return try {
            DriverManager.getConnection(url, properties).use { isCompatible(it, expectedSchema) }
        } catch (_: SQLException) {
            System.err.println("Could not verify the rollback schema.")
            false
        }
    }

    fun isCompatible(connection: Connection, expectedSchema: String?): Boolean {
        // Hold metadata locks on the tables first changed after the deployed V21 and V25 schemas.
        connection.autoCommit = false
        connection.createStatement().use { statement ->
            statement.queryTimeout = 5
            statement.executeQuery("SELECT id FROM dur_pregnancy LIMIT 0").close()
            statement.executeQuery("SELECT social_provider FROM `user` LIMIT 0").close()
            return statement.executeQuery(
                """
                SELECT c.COLUMN_TYPE, h.version,
                       EXISTS (SELECT 1 FROM information_schema.COLUMNS
                               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'dur_pregnancy'
                                 AND COLUMN_NAME = 'drug_code') AS v22_started,
                       EXISTS (SELECT 1 FROM information_schema.COLUMNS
                               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user'
                                 AND COLUMN_NAME = 'apple_refresh_token') AS apple_credentials_added,
                       EXISTS (SELECT 1 FROM information_schema.TABLES
                               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'apple_token_revocation') AS apple_outbox_added,
                       EXISTS (SELECT 1 FROM information_schema.TABLE_CONSTRAINTS
                               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'apple_token_revocation'
                                 AND CONSTRAINT_NAME = 'chk_apple_revocation_recovery_state'
                                 AND CONSTRAINT_TYPE = 'CHECK' AND ENFORCED = 'YES') AS apple_recovery_added,
                       EXISTS (SELECT 1 FROM information_schema.TABLES
                               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'user_social_account') AS social_accounts_added,
                       EXISTS (SELECT 1 FROM flyway_schema_history WHERE success = FALSE) AS failed
                FROM information_schema.COLUMNS c
                CROSS JOIN (SELECT version FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1) h
                WHERE c.TABLE_SCHEMA = DATABASE() AND c.TABLE_NAME = 'user' AND c.COLUMN_NAME = 'social_provider'
                """.trimIndent(),
            ).use { result ->
                if (!result.next() || result.getBoolean("failed")) return false
                val version = result.getString("version")
                val providerColumn = result.getString("COLUMN_TYPE")
                when (expectedSchema) {
                    "legacy-v21" -> version == "21" && providerColumn == "enum('GOOGLE')" &&
                        !result.getBoolean("v22_started")
                    "legacy-v25" -> version == "25" && providerColumn == "enum('GOOGLE')" &&
                        result.getBoolean("v22_started")
                    "provider-scoped-v1" -> version == "27" &&
                        providerColumn == "enum('GOOGLE','KAKAO','LEGACY','TEST')" &&
                        !result.getBoolean("apple_credentials_added")
                    "provider-scoped-v2" -> version == "28" &&
                        providerColumn == "enum('GOOGLE','KAKAO','LEGACY','TEST','APPLE')" &&
                        result.getBoolean("apple_credentials_added") && !result.getBoolean("apple_outbox_added")
                    "provider-scoped-v3" -> version == "29" &&
                        providerColumn == "enum('GOOGLE','KAKAO','LEGACY','TEST','APPLE')" &&
                        result.getBoolean("apple_credentials_added") && result.getBoolean("apple_outbox_added") &&
                        !result.getBoolean("apple_recovery_added")
                    "provider-scoped-v4" -> version == "30" &&
                        providerColumn == "enum('GOOGLE','KAKAO','LEGACY','TEST','APPLE')" &&
                        result.getBoolean("apple_credentials_added") && result.getBoolean("apple_outbox_added") &&
                        result.getBoolean("apple_recovery_added") && !result.getBoolean("social_accounts_added")
                    "provider-scoped-v5" -> (version == "31" || version == "32") &&
                        providerColumn == "enum('GOOGLE','KAKAO','LEGACY','TEST','APPLE')" &&
                        result.getBoolean("apple_credentials_added") && result.getBoolean("apple_outbox_added") &&
                        result.getBoolean("apple_recovery_added") && result.getBoolean("social_accounts_added")
                    else -> false
                }
            }
        }
    }
}
