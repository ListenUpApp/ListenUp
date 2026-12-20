package com.calypsan.listenup.server.hardcover

import com.calypsan.listenup.api.dto.admin.HardcoverApiTokenStatus
import com.calypsan.listenup.api.dto.hardcover.HardcoverBrokenReason
import com.calypsan.listenup.api.dto.hardcover.HardcoverConnection
import com.calypsan.listenup.api.notifications.NotificationEvent
import com.calypsan.listenup.server.db.UserRoleColumn
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest

private const val USER = "u1"
private const val ADMIN = "admin"

/** Sealed tokens before the dedicated key existed: keyed from the JWT secret. */
private val legacy = HardcoverTokenCipher(HardcoverTokenCipher.deriveKey("j".repeat(48)))

/** The dedicated Hardcover token key this server runs with. */
private val current = HardcoverTokenCipher(HardcoverTokenCipher.deriveTokenKey("h".repeat(48)))

/** Another server's key: neither of ours opens what it sealed. */
private val stranger = HardcoverTokenCipher(HardcoverTokenCipher.deriveKey("x".repeat(48)))

private class KeyMigrationRig(
    val sql: ListenUpDatabase,
) {
    val minted = MintedNotifications(sql)
    val connections = HardcoverConnectionStore(sql, current)
    val apiTokens = HardcoverApiTokenStore(sql, current)
    private val linker =
        HardcoverLinker(
            HardcoverOAuthClient(HttpClient(MockEngine { respond("{}") }), "id", "https://hc.test"),
            HardcoverGraphQlClient(HttpClient(MockEngine { respond("{}") })),
            connections,
            CoroutineScope(Dispatchers.Unconfined),
            HardcoverUserGate(),
            notifications = minted.emitter,
        )
    val migration = HardcoverKeyMigration(connections, apiTokens, legacy, current, linker, minted.emitter)

    init {
        sql.seedTestUser(USER)
        sql.seedTestUser(ADMIN, UserRoleColumn.ADMIN)
    }

    /** A connection row holding exactly [access] and [refresh] as its sealed tokens. */
    fun seedConnection(
        access: String,
        refresh: String,
        brokenReason: HardcoverBrokenReason? = null,
    ) {
        val _ =
            sql.hardcoverConnectionsQueries.upsertConnection(
                user_id = USER,
                hc_user_id = 42L,
                hc_username = "reader",
                access_token_enc = access,
                access_expires_at = Long.MAX_VALUE,
                refresh_token_enc = refresh,
                refresh_expires_at = Long.MAX_VALUE,
                scopes = HARDCOVER_SCOPES,
                connected_at = 0L,
            )
        if (brokenReason != null) {
            val _ = sql.hardcoverConnectionsQueries.markBroken(broken_reason = brokenReason.name, user_id = USER)
        }
    }

    /** The admin API token row holding exactly [sealed]. */
    fun seedApiToken(sealed: String) {
        val _ = sql.hardcoverApiTokenQueries.saveToken(token_enc = sealed, hc_username = "simon", set_at = 0L)
    }

    fun sealedRow() = sql.hardcoverConnectionsQueries.selectByUser(USER).executeAsOne()
}

private fun migrationTest(block: suspend KeyMigrationRig.() -> Unit) = withSqlDatabase { runTest { KeyMigrationRig(sql).block() } }

/**
 * Saved Hardcover tokens move from the JWT-derived key onto the dedicated one at start-up, and a token
 * neither key opens is recorded as broken and reported once.
 */
class HardcoverKeyMigrationTest :
    FunSpec({

        test("a connection sealed under the JWT key is re-sealed under the new key and stays healthy") {
            migrationTest {
                seedConnection(access = legacy.encrypt("a"), refresh = legacy.encrypt("r"))

                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 1, unreadable = 0)

                val healthy = connections.connectionFor(USER).shouldBeInstanceOf<StoredConnection.Healthy>()
                healthy.credentials.accessToken shouldBe "a"
                healthy.credentials.refreshToken shouldBe "r"
                current.decrypt(sealedRow().access_token_enc) shouldBe "a"
                current.decrypt(sealedRow().refresh_token_enc) shouldBe "r"
                minted.forUser(USER).shouldBeEmpty()
                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 0, unreadable = 0)
            }
        }

        test("a connection no key opens is marked CANNOT_DECRYPT and notified once, and a second run does nothing") {
            migrationTest {
                seedConnection(access = stranger.encrypt("a"), refresh = stranger.encrypt("r"))

                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 0, unreadable = 1)
                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 0, unreadable = 0)

                sealedRow().broken_reason shouldBe HardcoverBrokenReason.CANNOT_DECRYPT.name
                minted.forUser(USER) shouldBe listOf(NotificationEvent.HardcoverReconnect(HardcoverBrokenReason.CANNOT_DECRYPT))
            }
        }

        test("a connection already on the new key is left alone") {
            migrationTest {
                seedConnection(access = current.encrypt("a"), refresh = current.encrypt("r"))
                val before = sealedRow()

                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 0, unreadable = 0)

                sealedRow() shouldBe before
                minted.forUser(USER).shouldBeEmpty()
            }
        }

        test("a pair split across the two keys is re-sealed whole under the new key") {
            migrationTest {
                seedConnection(access = current.encrypt("a"), refresh = legacy.encrypt("r"))

                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 1, unreadable = 0)

                current.decrypt(sealedRow().access_token_enc) shouldBe "a"
                current.decrypt(sealedRow().refresh_token_enc) shouldBe "r"
                connections.connectionFor(USER).shouldBeInstanceOf<StoredConnection.Healthy>()
            }
        }

        test("a pair with one token no key opens is unreadable, even when the other opens") {
            migrationTest {
                seedConnection(access = current.encrypt("a"), refresh = stranger.encrypt("r"))

                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 0, unreadable = 1)

                sealedRow().broken_reason shouldBe HardcoverBrokenReason.CANNOT_DECRYPT.name
                minted.forUser(USER) shouldBe listOf(NotificationEvent.HardcoverReconnect(HardcoverBrokenReason.CANNOT_DECRYPT))
            }
        }

        test("a broken connection on the JWT key is re-sealed, so a disconnect can still revoke it, and keeps its reason unannounced") {
            migrationTest {
                seedConnection(
                    access = legacy.encrypt("a"),
                    refresh = legacy.encrypt("r"),
                    brokenReason = HardcoverBrokenReason.REVOKED,
                )

                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 1, unreadable = 0)
                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 0, unreadable = 0)

                sealedRow().broken_reason shouldBe HardcoverBrokenReason.REVOKED.name
                current.decrypt(sealedRow().access_token_enc) shouldBe "a"
                current.decrypt(sealedRow().refresh_token_enc) shouldBe "r"
                connections
                    .connectionFor(USER)
                    .shouldBeInstanceOf<StoredConnection.Broken>()
                    .credentials
                    ?.refreshToken shouldBe "r"
                connections.connectionState(USER) shouldBe HardcoverConnection.Broken(HardcoverBrokenReason.REVOKED, "reader")
                minted.forUser(USER).shouldBeEmpty()
            }
        }

        test("a broken connection no key opens is left alone, and not announced again") {
            migrationTest {
                seedConnection(
                    access = stranger.encrypt("a"),
                    refresh = stranger.encrypt("r"),
                    brokenReason = HardcoverBrokenReason.REVOKED,
                )
                val before = sealedRow()

                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 0, unreadable = 0)

                sealedRow() shouldBe before
                connections.connectionState(USER) shouldBe HardcoverConnection.Broken(HardcoverBrokenReason.REVOKED, "reader")
                minted.forUser(USER).shouldBeEmpty()
            }
        }

        test("the admin token sealed under the JWT key moves to the new key") {
            migrationTest {
                seedApiToken(legacy.encrypt("tok"))

                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 1, unreadable = 0)
                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 0, unreadable = 0)

                apiTokens.usable()?.token shouldBe "tok"
                minted.forUser(ADMIN).shouldBeEmpty()
            }
        }

        test("an admin token no key opens is marked unreadable and admins are told once") {
            migrationTest {
                seedApiToken(stranger.encrypt("tok"))

                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 0, unreadable = 1)
                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 0, unreadable = 0)

                apiTokens.status() shouldBe HardcoverApiTokenStatus.Rejected("simon", unreadable = true)
                sql.hardcoverApiTokenQueries
                    .selectToken()
                    .executeAsOne()
                    .unreadable_at
                    .shouldNotBeNull()
                minted.forUser(ADMIN) shouldBe listOf(NotificationEvent.HardcoverApiTokenUnusable(unreadable = true))
                minted.forUser(USER).shouldBeEmpty()
            }
        }

        test("an admin token already on the new key, or already rejected, is left alone") {
            migrationTest {
                seedApiToken(current.encrypt("tok"))
                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 0, unreadable = 0)

                seedApiToken(stranger.encrypt("tok"))
                val _ = sql.hardcoverApiTokenQueries.markRejected(rejected_at = 1L)
                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 0, unreadable = 0)

                sql.hardcoverApiTokenQueries
                    .selectToken()
                    .executeAsOne()
                    .unreadable_at
                    .shouldBeNull()
                minted.forUser(ADMIN).shouldBeEmpty()
            }
        }

        test("a token Hardcover rejected before the move still reads as rejected, whichever key sealed it, and nobody is told") {
            listOf(legacy, stranger).forEach { sealedBy ->
                migrationTest {
                    seedApiToken(sealedBy.encrypt("tok"))
                    val _ = sql.hardcoverApiTokenQueries.markRejected(rejected_at = 1L)

                    migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 0, unreadable = 0)

                    apiTokens.status() shouldBe HardcoverApiTokenStatus.Rejected("simon", unreadable = false)
                    minted.forUser(ADMIN).shouldBeEmpty()
                }
            }
        }

        test("nothing stored is a run with nothing to do") {
            migrationTest {
                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 0, unreadable = 0)
            }
        }

        test("a connection and the admin token on the old key move together, and the next boot finds nothing to do") {
            migrationTest {
                seedConnection(access = legacy.encrypt("a"), refresh = legacy.encrypt("r"))
                seedApiToken(legacy.encrypt("tok"))

                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 2, unreadable = 0)
                migration.run() shouldBe HardcoverKeyMigration.Report(migrated = 0, unreadable = 0)

                minted.forUser(USER).shouldBeEmpty()
                minted.forUser(ADMIN).shouldBeEmpty()
            }
        }
    })
