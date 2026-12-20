package com.calypsan.listenup.server.hardcover

import com.calypsan.listenup.api.dto.hardcover.HardcoverBrokenReason
import com.calypsan.listenup.api.notifications.NotificationEvent
import com.calypsan.listenup.server.backup.AfterRestore
import com.calypsan.listenup.server.logging.loggerFor
import com.calypsan.listenup.server.notifications.NotificationAudience
import com.calypsan.listenup.server.notifications.NotificationEmitter
import com.calypsan.listenup.server.util.runCatchingCancellable
import kotlin.time.Clock

/**
 * Moves every saved Hardcover token onto the dedicated token key. Runs at start-up, before the server takes a
 * request or starts push and pull (`Application.module`), and again after every live restore
 * ([AfterRestore]), since a restored database can hold tokens sealed under any key. A token sealed under the
 * old JWT-derived key ([legacy]) is opened and re-sealed under [current], so nobody has to reconnect. A token
 * neither key opens is recorded as broken, which tells whoever has to fix it: the listener for their
 * connection, the admins for the API token. One recorded that way on an earlier run that opens now, because the
 * right key is back, works again, and the notices about it are marked handled. A connection broken for any other
 * reason is still re-sealed when it opens, so a disconnect can revoke it, but keeps its reason and announces
 * nothing. Every write matches the sealed value it was opened from, so a token saved meanwhile is never
 * overwritten. A second run does nothing and sends nothing.
 */
class HardcoverKeyMigration(
    private val connections: HardcoverConnectionStore,
    private val apiTokens: HardcoverApiTokenStore,
    private val legacy: HardcoverTokenCipher,
    private val current: HardcoverTokenCipher,
    private val linker: HardcoverLinker,
    private val notifications: NotificationEmitter? = null,
    private val clock: Clock = Clock.System,
    private val wakeSync: suspend () -> Unit = {},
) : AfterRestore {
    /** What one run did: how many tokens it re-sealed, how many it found no key opens, and how many it failed on. */
    data class Report(
        val migrated: Int,
        val unreadable: Int,
        val failed: Int = 0,
    )

    /** Runs the pass and logs one summary line, counts only. A row that fails is logged and the rest still move. */
    suspend fun run(): Report {
        val outcomes =
            connections.sealedConnections().map { row ->
                orFailed("connection user=${row.userId}") { moveConnection(row.userId) }
            } + orFailed("admin API token") { moveApiToken() }
        val report =
            Report(
                migrated = outcomes.count { it == Outcome.MIGRATED },
                unreadable = outcomes.count { it == Outcome.UNREADABLE },
                failed = outcomes.count { it == Outcome.FAILED },
            )
        log.info {
            "hardcover keys: ${report.migrated} migrated, ${report.unreadable} unreadable, ${report.failed} failed"
        }
        return report
    }

    /**
     * The restored database replaced the one every held connection state was read from: moves its tokens,
     * puts each watching client back in step with it, then wakes push and pull ([wakeSync]), whose lanes
     * stopped if the database they were reading had no working connection.
     */
    override suspend fun afterRestore() {
        val _ = run()
        linker.reloadStates()
        wakeSync()
    }

    private enum class Outcome { UNCHANGED, MIGRATED, UNREADABLE, FAILED }

    private suspend fun orFailed(
        what: String,
        move: suspend () -> Outcome,
    ): Outcome =
        runCatchingCancellable { move() }.getOrElse { e ->
            log.error(e) { "hardcover keys: $what could not be moved; the next start tries again" }
            Outcome.FAILED
        }

    /**
     * Each token opens with [current] or else [legacy]; the pair is re-sealed whole once both open, and is
     * unreadable when either opens with neither. The row is read again under the user's lock, so it never
     * interleaves a disconnect or a refresh and never judges a pair already replaced.
     */
    private suspend fun moveConnection(userId: String): Outcome =
        linker.withUserLock(userId) {
            val row = connections.sealedConnection(userId) ?: return@withUserLock Outcome.UNCHANGED
            val access = open(row.accessTokenEnc)
            val refresh = open(row.refreshTokenEnc)
            if (access == null || refresh == null) {
                // Already broken, and already announced: nothing more to say.
                if (row.brokenReason != null) return@withUserLock Outcome.UNCHANGED
                linker.recordBreak(userId, HardcoverBrokenReason.CANNOT_DECRYPT, row.hardcoverUsername)
                return@withUserLock Outcome.UNREADABLE
            }
            val wasUnreadable = row.brokenReason == HardcoverBrokenReason.CANNOT_DECRYPT
            val onCurrent = current.opens(row.accessTokenEnc) && current.opens(row.refreshTokenEnc)
            if (onCurrent && !wasUnreadable) return@withUserLock Outcome.UNCHANGED
            // Re-sealing also clears an unreadable mark: the tokens have just been opened.
            if (!connections.reseal(userId = userId, accessToken = access, refreshToken = refresh, replacing = row)) {
                return@withUserLock Outcome.UNCHANGED
            }
            if (wasUnreadable) {
                log.info { "hardcover connection readable again: user=$userId" }
                notifications?.markTypeHandled(NotificationEvent.HardcoverReconnect(), atMs = nowMs(), userId = userId)
            }
            if (onCurrent) Outcome.UNCHANGED else Outcome.MIGRATED
        }

    /** Nothing to move when no admin token is stored, or Hardcover already rejected it. */
    private suspend fun moveApiToken(): Outcome {
        val sealed = apiTokens.sealedForMigration() ?: return Outcome.UNCHANGED
        val unusable = NotificationEvent.HardcoverApiTokenUnusable(unreadable = true)
        val token = open(sealed.tokenEnc)
        if (token == null) {
            if (!apiTokens.markUnreadable(sealed.tokenEnc)) return Outcome.UNCHANGED
            log.warn { "hardcover admin API token unreadable: admins asked to enter it again" }
            notifications?.emit(unusable, NotificationAudience.Admins)
            return Outcome.UNREADABLE
        }
        val onCurrent = current.opens(sealed.tokenEnc)
        if (onCurrent && !sealed.isUnreadable) return Outcome.UNCHANGED
        // Re-sealing also clears an unreadable mark: the token has just been opened.
        if (!apiTokens.reseal(token, replacing = sealed.tokenEnc)) return Outcome.UNCHANGED
        if (sealed.isUnreadable) {
            log.info { "hardcover admin API token readable again" }
            notifications?.markTypeHandled(unusable, atMs = nowMs())
        }
        return if (onCurrent) Outcome.UNCHANGED else Outcome.MIGRATED
    }

    private fun open(sealed: String): String? = current.decrypt(sealed) ?: legacy.decrypt(sealed)

    private fun HardcoverTokenCipher.opens(sealed: String): Boolean = decrypt(sealed) != null

    private fun nowMs() = clock.now().toEpochMilliseconds()

    private companion object {
        val log = loggerFor<HardcoverKeyMigration>()
    }
}
