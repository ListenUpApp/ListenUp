package com.calypsan.listenup.server.hardcover

import com.calypsan.listenup.api.dto.hardcover.HardcoverConnection
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.di.HARDCOVER_LEGACY_CIPHER
import com.calypsan.listenup.server.module
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.useIsolatedTestConfig
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.server.application.Application
import io.ktor.server.testing.testApplication
import java.io.File
import java.nio.file.Files
import org.koin.ktor.ext.get as koinGet

private const val USER = "hc-rotation-user"
private val JWT_A = "a".repeat(48)
private val JWT_B = "b".repeat(48)

/**
 * Restarts the real server on one database: a saved Hardcover connection survives rotating the JWT secret
 * (#1853), and a token still on the JWT-derived key is on the dedicated key before the server takes its first
 * request, so nothing that starts after the migration can read it as unopenable.
 */
class HardcoverKeyRotationBootTest :
    FunSpec({

        test("a Hardcover connection saved under one JWT secret is still healthy after a restart with another") {
            val db = freshDatabase()
            boot(db, JWT_A) {
                koinGet<ListenUpDatabase>().seedTestUser(USER)
                val _ =
                    koinGet<HardcoverConnectionStore>()
                        .save(USER, HardcoverMe(42, "reader"), HardcoverTokens("hc_at", "hc_rt", 604_800, HARDCOVER_SCOPES))
            }

            boot(db, JWT_B) {
                val healthy = koinGet<HardcoverConnectionStore>().connectionFor(USER).shouldBeInstanceOf<StoredConnection.Healthy>()
                healthy.credentials.refreshToken shouldBe "hc_rt"
                koinGet<HardcoverLinker>().observe(USER).value.shouldBeInstanceOf<HardcoverConnection.Connected>()
            }
        }

        test("a connection on the JWT-derived key is on the dedicated key by the time start-up finishes") {
            val db = freshDatabase()
            boot(db, JWT_A) {
                val sql = koinGet<ListenUpDatabase>()
                sql.seedTestUser(USER)
                val legacy = koinGet<HardcoverTokenCipher>(HARDCOVER_LEGACY_CIPHER)
                val _ =
                    sql.hardcoverConnectionsQueries.upsertConnection(
                        user_id = USER,
                        hc_user_id = 42L,
                        hc_username = "reader",
                        access_token_enc = legacy.encrypt("hc_at"),
                        access_expires_at = Long.MAX_VALUE,
                        refresh_token_enc = legacy.encrypt("hc_rt"),
                        refresh_expires_at = Long.MAX_VALUE,
                        scopes = HARDCOVER_SCOPES,
                        connected_at = 0L,
                    )
            }

            // Checked the moment module() returns: before the engine serves, and with no waiting.
            boot(db, JWT_A) {
                val row = koinGet<ListenUpDatabase>().hardcoverConnectionsQueries.selectByUser(USER).executeAsOne()
                row.broken_reason.shouldBeNull()
                val current = koinGet<HardcoverTokenCipher>()
                current.decrypt(row.access_token_enc) shouldBe "hc_at"
                current.decrypt(row.refresh_token_enc) shouldBe "hc_rt"
            }
        }
    })

private fun freshDatabase(): File = Files.createTempFile("listenup-hc-rotation-", ".db").toFile().apply { deleteOnExit() }

/** Boots the server on [db] with [jwtSecret], runs [block] as soon as `module()` returns, then stops it. */
private fun boot(
    db: File,
    jwtSecret: String,
    block: suspend Application.() -> Unit,
) = testApplication {
    // Port 9 (discard) refuses every call, so a push or pull starting at boot never reaches Hardcover.
    useIsolatedTestConfig(hardcoverApiBaseUrl = "http://127.0.0.1:9", databaseFile = db, jwtSecret = jwtSecret)
    application {
        module()
        block()
    }
    startApplication()
}
