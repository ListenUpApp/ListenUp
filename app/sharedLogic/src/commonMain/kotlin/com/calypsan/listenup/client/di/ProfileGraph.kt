package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.core.endsWithin
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.data.repository.AuthRepositoryImpl
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.remote.RpcCacheInvalidator
import com.calypsan.listenup.client.data.sync.ConnectionState
import com.calypsan.listenup.client.data.sync.OutboxUnsentEdits
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.data.sync.SyncEngineState
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.domain.repository.UnsentEdits
import com.calypsan.listenup.client.download.DownloadService
import com.calypsan.listenup.client.playback.ListeningEventRecorder
import com.calypsan.listenup.client.playback.NativePlayerEngine
import com.calypsan.listenup.client.playback.PlayerEngine
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.client.playback.SessionState
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.Koin
import org.koin.core.qualifier.named
import kotlin.time.Duration.Companion.seconds

private val logger = KotlinLogging.logger {}

/** How long a closing profile, or one signing out, tries to send its unsent edits. */
private val SEND_TIMEOUT = 2.seconds

/** How long a token refresh under way may take to land. Whoever comes next waits for it. */
private val REFRESH_TIMEOUT = 2.seconds

/** How long the player's last saves may hold up a sign-out. */
private val SAVES_TIMEOUT = 2.seconds

/** How long the last jobs may take to end before the log says which they are. */
private val SLOW_CLOSE = 1.seconds

/**
 * Closes everything one profile's graph has open. The order is the point: nothing may still be able to write when the
 * database closes. The caller then stops Koin.
 *
 * Nobody is signed out. The tokens, the library and any unsent edit stay in the profile's own storage for next time.
 */
internal suspend fun closeProfileGraph(koin: Koin) {
    saveWhatIsHeld(koin)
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

/**
 * Saves a finish they could still take back and the place of a book that plays, and waits for their last places and an
 * Undo: edits to send too. What plays goes on playing.
 */
internal suspend fun saveWhatIsHeld(koin: Koin) {
    val tracker = koin.getOrNull<ProgressTracker>() ?: return
    val engine = koin.getOrNull<PlayerEngine>()
    tracker.heldFinish.saveNow()
    if (engine != null) tracker.savePlaceIn(engine)
    tracker.places.awaitWaiting()
}

/** Ends the player's saves before the library they are for is emptied, or gives them up. */
internal suspend fun settleSaves(koin: Koin) {
    koin.getOrNull<ProgressTracker>()?.run { places.settle(SAVES_TIMEOUT) }
}

/**
 * Saves where [engine] is in the book it plays, as the player's own tick does every few seconds: what was heard since the
 * last one would be lost. A tick never finishes a book, not even in its end credits; stopping it there does, as pausing
 * or closing it does, so a sign-out that goes through finishes it ([stopAndSendTheRest]).
 */
private fun ProgressTracker.savePlaceIn(engine: PlayerEngine) {
    val playing = (sessionState.value as? SessionState.Active)?.bookId ?: return
    // While another book loads, the place is already in that one.
    if (engine.loadedBookId.value != playing) return
    onPositionUpdate(playing, engine.positionMs.value, engine.speed.value)
}

/**
 * Stops what plays and sends what was heard since the player last saved: signing out drops what the server doesn't have.
 * Once it has stopped, saving and sending take [SEND_TIMEOUT] at most. With nothing playing there is nothing new to send, and a server that has just left
 * [UnsentEdits.send] unanswered isn't asked again.
 */
internal suspend fun stopAndSendTheRest(koin: Koin) {
    val engine = koin.getOrNull<PlayerEngine>() ?: return
    val playing = engine.loadedBookId.value?.takeIf { koin.get<ProgressTracker>().isListeningTo(it) }
    val reachedMs = engine.positionMs.value
    withContext(koin.get<CoroutineScope>(named(PLAYER_SCOPE)).coroutineContext.minusKey(Job)) {
        if (engine is NativePlayerEngine) engine.stopAndWait() else engine.stop()
    }
    if (playing == null || koin.getOrNull<OutboxUnsentEdits>()?.ranOutOfTime == true) return
    sendUnsentEdits(koin) {
        // The player ends the listen itself, on a job nobody can wait for. Whichever comes second finds it ended.
        koin.get<ListeningEventRecorder>().onPause(playing.value, reachedMs)
        koin.get<ProgressTracker>().places.awaitWaiting()
    }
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
 *
 * @param saveFirst Saves what is to go out too, within the same time.
 */
private suspend fun sendUnsentEdits(
    koin: Koin,
    saveFirst: suspend () -> Unit = {},
) {
    if (koin.get<SyncEngineState>().value.connection !is ConnectionState.Connected) return
    val queue = koin.get<PendingOperationQueue>()
    // One drain sends one edit per book, shelf and so on; keep going while that gets anywhere. An edit still
    // waiting after a failure is tried too.
    val isSent =
        endsWithin(SEND_TIMEOUT) {
            saveFirst()
            while (queue.drain(ignoringWaits = true).madeProgress) logger.debug { "Sent a wave of edits" }
        }
    if (!isSent) logger.info { "Some edits weren't sent before the library closes" }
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
