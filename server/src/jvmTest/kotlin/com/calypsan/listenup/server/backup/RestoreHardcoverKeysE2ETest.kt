package com.calypsan.listenup.server.backup

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.backup.RestoreResult
import com.calypsan.listenup.api.dto.hardcover.HardcoverBrokenReason
import com.calypsan.listenup.api.dto.hardcover.HardcoverConnection
import com.calypsan.listenup.api.notifications.NotificationEvent
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BackupId
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.di.HARDCOVER_LEGACY_CIPHER
import com.calypsan.listenup.server.hardcover.HARDCOVER_SCOPES
import com.calypsan.listenup.server.hardcover.HardcoverLinker
import com.calypsan.listenup.server.hardcover.HardcoverTokenCipher
import com.calypsan.listenup.server.module
import com.calypsan.listenup.server.scheduler.StatsFreshnessSweepTask
import com.calypsan.listenup.server.testing.seedTestUser
import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.nondeterministic.eventually
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.seconds
import org.koin.ktor.ext.get as koinGet
import org.koin.ktor.ext.getKoin

private const val USER = "hc-restore-user"

/**
 * A live restore swaps the database in after start-up's Hardcover key migration has already run, so the
 * restore itself moves the restored tokens onto the dedicated key: a backup from before that key existed
 * comes back healthy, and one whose tokens no key here opens comes back broken, with its owner told once.
 * A client already watching the connection sees the restored state, not the one it held before.
 */
class RestoreHardcoverKeysE2ETest :
    FunSpec({

        test("a restored connection sealed under the JWT-derived key comes back healthy, on the dedicated key") {
            restoreRig { legacy, _ ->
                seal(legacy)
                restoreOver()

                val row = sealedRow()
                row.broken_reason.shouldBeNull()
                current().decrypt(row.access_token_enc) shouldBe "hc_at"
                current().decrypt(row.refresh_token_enc) shouldBe "hc_rt"
                application
                    .koinGet<HardcoverLinker>()
                    .observe(USER)
                    .value
                    .shouldBeInstanceOf<HardcoverConnection.Connected>()
                notificationsFor(USER) shouldBe []
            }
        }

        test("a restored connection syncs at once, without waiting for a restart") {
            restoreRig { legacy, _ ->
                seal(legacy)
                bearersSeen.shouldBeEmpty()

                restoreOver()

                eventually(10.seconds) { bearersSeen shouldContain "Bearer hc_at" }
            }
        }

        test("a restored connection no key here opens is saved as CANNOT_DECRYPT and announced exactly once") {
            restoreRig { _, stranger ->
                seal(stranger)
                restoreOver()

                sealedRow().broken_reason shouldBe HardcoverBrokenReason.CANNOT_DECRYPT.name
                application.koinGet<HardcoverLinker>().observe(USER).value shouldBe
                    HardcoverConnection.Broken(HardcoverBrokenReason.CANNOT_DECRYPT, "reader")
                notificationsFor(USER) shouldBe
                    [NotificationEvent.HardcoverReconnect(HardcoverBrokenReason.CANNOT_DECRYPT)]
            }
        }

        test("the running server hands the stats sweep to a restore, so old totals are corrected after it") {
            restoreRig { _, _ ->
                application.getKoin().getAll<AfterRestore>() shouldContain application.koinGet<StatsFreshnessSweepTask>()
            }
        }
    })

private class RestoreRig(
    val builder: ApplicationTestBuilder,
    /** The `Authorization` of every request the stand-in Hardcover has received. */
    val bearersSeen: List<String>,
) {
    val application get() = builder.application
    private val sql get() = application.koinGet<ListenUpDatabase>()

    fun current(): HardcoverTokenCipher = application.koinGet<HardcoverTokenCipher>()

    fun legacy(): HardcoverTokenCipher = application.koinGet<HardcoverTokenCipher>(HARDCOVER_LEGACY_CIPHER)

    /**
     * Writes [USER]'s connection with both tokens sealed by [cipher], after start-up's migration ran, and
     * has the linker hold a state for it, as a watching client would.
     */
    suspend fun seal(cipher: HardcoverTokenCipher) {
        sql.seedTestUser(USER)
        val _ =
            sql.hardcoverConnectionsQueries.upsertConnection(
                user_id = USER,
                hc_user_id = 42L,
                hc_username = "reader",
                access_token_enc = cipher.encrypt("hc_at"),
                access_expires_at = Long.MAX_VALUE,
                refresh_token_enc = cipher.encrypt("hc_rt"),
                refresh_expires_at = Long.MAX_VALUE,
                scopes = HARDCOVER_SCOPES,
                connected_at = 0L,
            )
        val _ = application.koinGet<HardcoverLinker>().observe(USER)
    }

    /** Backs the database up as it stands, and restores that backup over it. */
    suspend fun restoreOver() {
        val _ = application.koinGet<BackupArchive>().create("hc-keys", includeImages = false) {}
        application
            .koinGet<RestoreOrchestrator>()
            .restore(BackupId("hc-keys"))
            .shouldBeInstanceOf<AppResult.Success<RestoreResult>>()
    }

    fun sealedRow() = sql.hardcoverConnectionsQueries.selectByUser(USER).executeAsOne()

    fun notificationsFor(userId: String): List<NotificationEvent> =
        sql.notificationsQueries
            .selectLiveIdsForUserOldestFirst(userId, Long.MAX_VALUE)
            .executeAsList()
            .map { id ->
                contractJson.decodeFromString(
                    NotificationEvent.serializer(),
                    sql.notificationsQueries
                        .selectById(id)
                        .executeAsOne()
                        .payload,
                )
            }
}

/** Boots the full server on a fresh database and home, and hands [block] the JWT-derived and a stranger's cipher. */
private fun restoreRig(block: suspend RestoreRig.(legacy: HardcoverTokenCipher, stranger: HardcoverTokenCipher) -> Unit) {
    val home = Files.createTempDirectory("restore-hardcover-keys-")
    val bearersSeen = CopyOnWriteArrayList<String>()
    // Stands in for Hardcover, so the woken sync never leaves this machine: records who asked, and fails every call.
    val hardcover = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    hardcover.createContext("/") { exchange ->
        exchange.requestHeaders.getFirst("Authorization")?.let(bearersSeen::add)
        exchange.sendResponseHeaders(500, -1)
        exchange.close()
    }
    hardcover.start()
    try {
        testApplication {
            environment {
                val db = Files.createTempFile(home, "listenup-", ".db").toFile()
                config =
                    MapApplicationConfig(
                        "database.jdbcUrl" to "jdbc:sqlite:${db.absolutePath}",
                        "auth.refreshPepper" to "x".repeat(32),
                        "jwt.secret" to "x".repeat(32),
                        "hardcover.tokenKey" to "h".repeat(48),
                        "hardcover.apiBaseUrl" to "http://127.0.0.1:${hardcover.address.port}",
                        "jwt.issuer" to "listenup",
                        "jwt.audience" to "listenup-client",
                        "registration.policy" to "OPEN",
                        "mdns.enabled" to "false",
                        "scanner.watchEnabled" to "false",
                        "transcode.probeOnStartup" to "false",
                        "listenup.home" to home.toString(),
                    )
            }
            application { module() }
            startApplication()
            val rig = RestoreRig(this, bearersSeen)
            rig.block(rig.legacy(), HardcoverTokenCipher(HardcoverTokenCipher.deriveKey("s".repeat(48))))
        }
    } finally {
        hardcover.stop(0)
        home.toFile().deleteRecursively()
    }
}
