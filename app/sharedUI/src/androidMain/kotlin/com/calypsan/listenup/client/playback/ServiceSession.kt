package com.calypsan.listenup.client.playback

import android.os.Bundle
import android.os.Looper
import androidx.annotation.OptIn
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.calypsan.listenup.client.automotive.BrowseTree
import com.calypsan.listenup.client.automotive.browseRoot
import com.calypsan.listenup.client.automotive.refreshEveryNode
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The playback service's one library session, passed from profile to profile.
 *
 * Android remembers the binder a media browser was first given and hands it to every later one while the service lives.
 * A session replaced after that leaves a connected car talking to a dead one, so once a browser has asked
 * ([promise]) the session stays and only what is behind it changes. Until then it goes with its profile.
 */
@OptIn(UnstableApi::class)
internal class ServiceSession(
    private val build: (Player, MediaLibrarySession.Callback) -> MediaLibrarySession,
    private val letGo: (MediaLibrarySession) -> Unit,
    private val nobody: NobodysLibrary,
) {
    private val answers = PassedOnCallback(nobody)
    private var isPromised = false

    var current: MediaLibrarySession? = null
        private set

    /** Whether a car is browsing while nobody's library is open, or was when the last one closed. */
    val isCarHere: Boolean get() = nobody.isCarHere

    /** A media browser is about to be given the session, whether or not anybody's library is open. */
    fun promise() {
        isPromised = true
        if (current == null) current = build(NothingToPlay(), answers)
    }

    /** Puts one person's [player] and library behind the session. */
    fun open(
        player: Player,
        callback: MediaLibrarySession.Callback,
    ): MediaLibrarySession {
        answers.current = callback
        val kept = current
        if (kept == null) return build(player, answers).also { current = it }
        kept.player = player
        // What each may do was settled as it connected, by whoever answered then.
        kept.connectedControllers.forEach { kept.admit(it, callback) }
        kept.refreshEveryNode()
        return kept
    }

    /** Takes that person's things back out of the session. Call before their player is released. */
    fun close(isCarHere: Boolean) {
        nobody.isCarHere = isCarHere
        answers.current = nobody
        if (isPromised) {
            current?.run {
                player = NothingToPlay()
                refreshEveryNode()
            }
        } else {
            release()
        }
    }

    /** The car has gone while nobody's library was open. */
    fun carLeft() {
        nobody.isCarHere = false
    }

    /** Ends the session with the service. */
    fun release() {
        current?.let { session ->
            letGo(session)
            session.release()
        }
        current = null
    }

    private fun MediaLibrarySession.admit(
        controller: MediaSession.ControllerInfo,
        callback: MediaLibrarySession.Callback,
    ) {
        val terms = callback.onConnect(this, controller)
        if (!terms.isAccepted) return
        setAvailableCommands(controller, terms.availableSessionCommands, terms.availablePlayerCommands)
        terms.mediaButtonPreferences?.let { buttons -> setMediaButtonPreferences(controller, buttons) }
    }
}

/**
 * What a car is told while nobody's library is open: to go to the phone. It offers nothing to tap, since a profile can't
 * be chosen while driving. [words] finds the sentence in the phone's language.
 */
@OptIn(UnstableApi::class)
internal class NobodysLibrary(
    private val scope: CoroutineScope,
    private val words: suspend () -> String,
) : MediaLibrarySession.Callback {
    var isCarHere = false

    override fun onConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
    ): MediaSession.ConnectionResult {
        if (controller.asksWhatToResume()) return MediaSession.ConnectionResult.reject()
        return session.buildConnectionResultFor(
            controller = controller,
            trust = session.classifyController(controller),
            customSessionCommands = [],
            mediaButtons = [],
        )
    }

    // The root answers whoever asks: a car takes an error here for an app that doesn't work.
    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        if (session.classifyController(browser) == ControllerTrust.AUTO_OR_AUTOMOTIVE) isCarHere = true
        return Futures.immediateFuture(LibraryResult.ofItem(browseRoot(), params))
    }

    override fun onSubscribe(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> =
        Futures.immediateFuture(
            if (BrowseTree.isBrowsable(parentId)) {
                LibraryResult.ofVoid(params)
            } else {
                LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
            },
        )

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = goToThePhone()

    override fun onGetItem(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> = goToThePhone()

    override fun onSearch(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> = goToThePhone()

    private fun <T : Any> goToThePhone(): ListenableFuture<LibraryResult<T>> =
        CallbackToFutureAdapter.getFuture { completer ->
            scope.launch {
                try {
                    completer.set(
                        LibraryResult.ofError(
                            SessionError(SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED, words()),
                        ),
                    )
                } catch (e: CancellationException) {
                    completer.setCancelled()
                    throw e
                }
            }
            "ChooseProfileOnPhone"
        }
}

/** A player with nothing in it, for a session nobody's library is behind. */
@OptIn(UnstableApi::class)
private class NothingToPlay : SimpleBasePlayer(Looper.getMainLooper()) {
    override fun getState(): State = State.Builder().build()
}

/** Asks whichever library is open. A session keeps the callback it was built with, and its library changes. */
@OptIn(UnstableApi::class)
private class PassedOnCallback(
    var current: MediaLibrarySession.Callback,
) : MediaLibrarySession.Callback {
    override fun onConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
    ): MediaSession.ConnectionResult = current.onConnect(session, controller)

    override fun onDisconnected(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
    ) = current.onDisconnected(session, controller)

    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> = current.onGetLibraryRoot(session, browser, params)

    override fun onSubscribe(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> = current.onSubscribe(session, browser, parentId, params)

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
        current.onGetChildren(session, browser, parentId, page, pageSize, params)

    override fun onGetItem(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> = current.onGetItem(session, browser, mediaId)

    override fun onSearch(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> = current.onSearch(session, browser, query, params)

    override fun onGetSearchResult(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
        current.onGetSearchResult(session, browser, query, page, pageSize, params)

    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: List<MediaItem>,
    ): ListenableFuture<List<MediaItem>> = current.onAddMediaItems(mediaSession, controller, mediaItems)

    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
        current.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)

    override fun onPlaybackResumption(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        isForPlayback: Boolean,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
        current.onPlaybackResumption(mediaSession, controller, isForPlayback)

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> = current.onCustomCommand(session, controller, customCommand, args)
}
