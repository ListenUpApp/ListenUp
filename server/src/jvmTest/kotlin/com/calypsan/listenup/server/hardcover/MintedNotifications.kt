package com.calypsan.listenup.server.hardcover

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.notifications.NotificationEvent
import com.calypsan.listenup.api.push.PushPayload
import com.calypsan.listenup.server.api.RecordingPushNotifier
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.Notifications
import com.calypsan.listenup.server.notifications.NotificationEmitter
import com.calypsan.listenup.server.notifications.NotificationPrefsRepository
import com.calypsan.listenup.server.push.PushNotifier
import com.calypsan.listenup.server.push.PushWatcher
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.NotificationRepository
import com.calypsan.listenup.server.sync.SyncRegistry
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * A real [NotificationEmitter] over the test database, and a way to read back what it minted for a
 * user, so a Hardcover spec asserts on the inbox rows a listener would see.
 */
class MintedNotifications(
    private val sql: ListenUpDatabase,
    notifier: PushNotifier = RecordingPushNotifier(),
) {
    val emitter =
        NotificationEmitter(
            db = sql,
            repo = NotificationRepository(db = sql, bus = ChangeBus(), registry = SyncRegistry(), clock = Clock.System),
            prefs = NotificationPrefsRepository(sql),
            notifier = notifier,
            pushScope = CoroutineScope(Dispatchers.Unconfined),
        )

    /** Every live notification [userId] holds, oldest first. */
    fun forUser(userId: String): List<NotificationEvent> = rowsFor(userId).map(::eventOf)

    /** The ones [userId] has not read, oldest first. */
    fun unreadFor(userId: String): List<NotificationEvent> =
        rowsFor(userId).filter { it.read_at == null }.map(::eventOf)

    private fun rowsFor(userId: String): List<Notifications> =
        sql.notificationsQueries
            .selectLiveIdsForUserOldestFirst(userId, Long.MAX_VALUE)
            .executeAsList()
            .map { id -> sql.notificationsQueries.selectById(id).executeAsOne() }

    private fun eventOf(row: Notifications): NotificationEvent =
        contractJson.decodeFromString(NotificationEvent.serializer(), row.payload)
}

/** A relay that never answers: every send waits forever. */
class HangingPushNotifier : PushNotifier {
    override suspend fun notify(
        userId: String,
        payload: PushPayload,
    ): Unit = awaitCancellation()

    override suspend fun notifyWatchers(
        watchers: List<PushWatcher>,
        payload: PushPayload,
    ): Unit = awaitCancellation()
}

/** Runs [block], failing when it takes longer than ten real seconds, as anything waiting on a hung relay would. */
suspend fun <T> inRealTime(block: suspend () -> T): T =
    withContext(Dispatchers.Default) { withTimeout(10.seconds) { block() } }
