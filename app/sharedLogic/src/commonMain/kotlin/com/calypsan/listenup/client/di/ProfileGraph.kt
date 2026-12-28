package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.data.repository.AuthRepositoryImpl
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.remote.RpcCacheInvalidator
import com.calypsan.listenup.client.data.sync.ConnectionState
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.data.sync.SyncEngineState
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.download.DownloadService
import com.calypsan.listenup.client.playback.ProgressTracker
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.Koin
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private val logger = KotlinLogging.logger {}

/** How long a closing profile tries to send its unsent edits. */
private val SEND_TIMEOUT = 2.seconds

/** How long a token refresh under way may take to land. Whoever comes next waits for it. */
private val REFRESH_TIMEOUT = 2.seconds

/** How long the last jobs may take to end before the log says which they are. */
private val SLOW_CLOSE = 1.seconds

/**
 * Closes everything one profile's graph has open. The order is the point: nothing may still be able to write when the
 * database closes. The caller then stops Koin.
 *
 * Nobody is signed out. The tokens, the library and any unsent edit stay in the profile's own storage for next time.
 */
internal suspend fun closeProfileGraph(koin: Koin) {
    // A finish they could still take back, their last places and an Undo may still wait. They are edits to send too.
    koin.getOrNull<ProgressTracker>()?.run {
        heldFinish.saveNow()
        places.awaitWaiting()
    }
    sendUnsentEdits(koin)
    koin.get<SyncRepository>().disconnect()
    val _ = withTimeoutOrNull(REFRESH_TIMEOUT) { (koin.get<AuthRepository>() as? AuthRepositoryImpl)?.awaitRefresh() }
    koin.get<DownloadService>().haltAll()
    koin.get<RpcCacheInvalidator>().invalidateAll()
    endJobs(koin.getAll<CoroutineScope>().mapNotNull { it.coroutineContext[Job] })
    // Again: a job may have opened a connection on its way out.
    koin.get<RpcCacheInvalidator>().invalidateAll()
    koin.get<ListenUpDatabase>().close()
}

/** Saves a finish the listener could still take back, and sends it: signing out drops what the server doesn't have. */
internal suspend fun sendHeldFinish(koin: Koin) {
    val finish = koin.getOrNull<ProgressTracker>()?.run { heldFinish.takeIf { it.isHeld } } ?: return
    finish.saveNow()
    sendUnsentEdits(koin)
}

/**
 * Sends what it can while connected. Offline it doesn't try: the edits wait in this profile's database and go out when
 * it is next opened.
 */
private suspend fun sendUnsentEdits(koin: Koin) {
    if (koin.get<SyncEngineState>().value.connection !is ConnectionState.Connected) return
    val queue = koin.get<PendingOperationQueue>()
    // One drain sends one edit per book, shelf and so on; keep going while that gets anywhere.
    val isSent =
        endsWithin(SEND_TIMEOUT) {
            while (queue.drain().madeProgress) logger.debug { "Sent a wave of edits" }
        }
    if (!isSent) logger.info { "A closing profile keeps some edits to send next time" }
}

/**
 * Runs [block], for [limit] at most. False when it was stopped then.
 *
 * It is stopped by an ordinary cancel, not by `withTimeout` around it: Room takes any timeout for its own while it waits
 * for a busy database, and then waits again, forever. So don't call this inside a `withTimeout` either: that brings it back.
 */
internal suspend fun endsWithin(
    limit: Duration,
    block: suspend () -> Unit,
): Boolean =
    coroutineScope {
        val work = launch { block() }
        val isDone = withTimeoutOrNull(limit) { work.join() } != null
        if (!isDone) work.cancel()
        isDone
    }

/**
 * Cancels [jobs] and waits for all of them, however long that takes: a timeout here would close the database under a
 * job that is still writing. A slow one is named in the log.
 */
private suspend fun endJobs(jobs: List<Job>) {
    jobs.forEach { it.cancel() }
    if (withTimeoutOrNull(SLOW_CLOSE) { jobs.joinAll() } == null) {
        val waitingFor = jobs.flatMap { it.children }.filterNot { it.isCompleted }
        logger.warn { "Closing a profile is waiting for $waitingFor" }
        jobs.joinAll()
    }
}
