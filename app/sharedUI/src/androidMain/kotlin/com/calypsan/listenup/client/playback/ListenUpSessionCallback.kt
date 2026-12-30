package com.calypsan.listenup.client.playback

import android.content.Context
import android.os.Bundle
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.calypsan.listenup.client.automotive.AutoBrowseErrors
import com.calypsan.listenup.client.automotive.BrowseTree
import com.calypsan.listenup.client.automotive.CarSignIn
import com.calypsan.listenup.client.automotive.BrowseTreeProvider
import com.calypsan.listenup.client.automotive.CoverUri
import com.calypsan.listenup.client.automotive.CustomActions
import com.calypsan.listenup.client.automotive.OpenContinueListening
import com.calypsan.listenup.client.automotive.browseNeedsSignIn
import com.calypsan.listenup.client.automotive.isLastPage
import com.calypsan.listenup.client.automotive.paginate
import com.calypsan.listenup.client.automotive.refreshAtWallChanges
import com.calypsan.listenup.client.automotive.refreshNode
import com.calypsan.listenup.client.automotive.toSessionError
import com.calypsan.listenup.client.localization.SystemStrings
import com.calypsan.listenup.client.localization.SystemStringsHolder
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

/**
 * The Media3 session callback: browse tree, search, voice intents and custom commands.
 *
 * Extracted from `PlaybackService`, where it was a 736-line `inner class` reaching freely into
 * service state. Its dependencies are now named in the constructor, which is what makes it
 * testable — [PlaybackTransport] can be faked, where the enclosing service could not be.
 */
private val logger = KotlinLogging.logger {}

/** Cap on remembered voice/browse search results, keyed by query. */
private const val MAX_SEARCH_CACHE_SIZE = 5

internal class ListenUpSessionCallback(
    private val context: Context,
    private val playbackManager: PlaybackManager,
    private val browseTree: BrowseTreeProvider,
    private val mediaResolver: SessionMediaResolver,
    private val carSignIn: CarSignIn,
    private val openContinueListening: OpenContinueListening,
    private val serviceScope: CoroutineScope,
    private val transport: PlaybackTransport,
    private val parts: PlayingParts,
    private val uriPermissionGranter: UriPermissionGranter,
    private val strings: SystemStringsHolder,
    private val skipIntervals: SkipIntervalsHolder,
) : MediaLibrarySession.Callback {
    private val customCommandHandler =
        SessionCustomCommandHandler(
            playbackManager = playbackManager,
            transport = transport,
            skipIntervals = skipIntervals,
        )

    private val startsInFlight = StartsInFlight(serviceScope)

    /** Catalog snapshot for this call. Read per use, so a locale change lands on the next one. */
    private val copy: SystemStrings get() = strings.current

    override fun onConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
    ): MediaSession.ConnectionResult {
        if (controller.asksWhatToResume()) return MediaSession.ConnectionResult.reject()

        val customCommands =
            AudiobookNotificationProvider.getCustomCommands() +
                listOf(CustomActions.cycleSpeedCommand(), CustomActions.seekToBookPositionCommand())

        val trust = session.classifyController(controller)
        // controllerVersion is logged because the whole signed-out Auto design rests on it being
        // LEGACY_CONTROLLER_VERSION: Media3 replicates a browse error into the platform playback
        // state for legacy browsers ONLY. If a head unit ever connects as a Media3 controller
        // instead, the sign-in wall silently stops being replicated and nothing else says so.
        logger.debug {
            "onConnect from ${controller.packageName} classified as $trust " +
                "(controllerVersion=${controller.controllerVersion})"
        }
        if (mayAccessCoverArt(trust)) {
            grantCoverArtAccess(controller.packageName)
        }
        return session.buildConnectionResultFor(
            controller = controller,
            trust = trust,
            customSessionCommands = customCommands,
            mediaButtons =
                mediaButtonsFor(
                    trust = trust,
                    backwardSec = skipIntervals.backwardSec,
                    forwardSec = skipIntervals.forwardSec,
                    words = copy,
                ),
        )
    }

    /**
     * Ends the visit of a car that browses as a Media3 controller. The app's own controller, which comes and goes with
     * the app's screens, ends nothing. A legacy browser, as every head unit is today, never gets here for leaving
     * (Media3 only times its transport controls out): its service binding says so, in [PlaybackService.onUnbind].
     */
    override fun onDisconnected(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
    ) {
        val isLegacy = controller.controllerVersion == MediaSession.ControllerInfo.LEGACY_CONTROLLER_VERSION
        if (!isLegacy && session.classifyController(controller) == ControllerTrust.AUTO_OR_AUTOMOTIVE) carSignIn.leave()
        (session as? MediaLibrarySession)?.let { openContinueListening.closed(it, controller) }
    }

    /**
     * Grants [packageName] read access to every book cover.
     *
     * `CoverContentProvider` is not exported, so a controller can only reach it through an
     * explicit grant. The prefix URI (via [uriPermissionGranter]) covers the whole `/covers`
     * path, so this is one grant per connection rather than one per book.
     *
     * Best-effort: a failure here costs cover art, never playback, so it must not break the
     * connection.
     *
     * `internal`, not `private`: this is the branch's highest-risk line — swapping the grantee
     * package and the URI produces no crash and no compile error, just silently blank covers in
     * a car — so [ListenUpSessionCallbackTest] calls it directly rather than only through the
     * pure [mayAccessCoverArt] policy check.
     */
    internal fun grantCoverArtAccess(packageName: String) {
        try {
            uriPermissionGranter.grantRead(packageName, CoverUri.prefixUri(context.packageName))
            logger.debug { "Granted cover art access to $packageName" }
        } catch (e: SecurityException) {
            logger.warn(e) { "Could not grant cover art access to $packageName" }
        }
    }

    // ========== Browse Operations ==========

    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        val trust = session.classifyController(browser)
        if (trust == ControllerTrust.UNKNOWN) {
            logger.debug { "onGetLibraryRoot rejected for untrusted controller: ${browser.packageName}" }
            return Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_PERMISSION_DENIED))
        }
        if (trust == ControllerTrust.AUTO_OR_AUTOMOTIVE) carSignIn.arrive()
        // ⛔ The root NEVER gates on sign-in, however signed out we are. A root that errors leaves
        // the browser with no content hierarchy, and the head unit answers "ListenUp doesn't seem
        // to be working right now" — the app reads as broken rather than as signed out, and there
        // is no sign-in prompt left to act on. It cost a Play policy rejection (Auto App Quality:
        // "app does not load in the Android Auto environment"), reachable on any fresh install,
        // and guaranteed for a reviewer: ListenUp is self-hosted, so they have no server to sign
        // in to. Google's guidance is explicit that onGetRoot returns a non-null root quickly and
        // that authentication does not belong in it.
        //
        // The gate is not lost, it sits one level down: onGetChildren still answers with the typed
        // signed-out error carrying the sign-in action, which is the surface Auto can actually
        // render as a prompt. Both halves are pinned in ListenUpSessionCallbackTest.
        logger.debug { "onGetLibraryRoot" }
        val root = browseTree.getRoot()
        return Futures.immediateFuture(LibraryResult.ofItem(root, params))
    }

    /**
     * Accepts a subscription to any node the tree can serve, whatever the sign-in says.
     *
     * Media3's default asks [onGetItem] and keeps the subscription only if it answers with a browsable item. Behind
     * the sign-in wall that is an error, so a car that connected signed out was subscribed to nothing: it could not be
     * told when the wall came down, and kept it until the driver browsed again. The wall is [onGetChildren]'s answer;
     * a subscription only says who to tell when that answer changes. An id the tree doesn't know is still refused.
     */
    override fun onSubscribe(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> {
        if (!BrowseTree.isBrowsable(parentId)) {
            return Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))
        }
        if (parentId == BrowseTree.ROOT) keepRootCurrent(session)
        if (parentId == BrowseTree.CONTINUE_LISTENING) openContinueListening.opened(session)
        if (browser.controllerVersion != MediaSession.ControllerInfo.LEGACY_CONTROLLER_VERSION) {
            // As the default does: a legacy browser is sent the children as it subscribes, a Media3 one asks when told.
            session.notifyChildrenChanged(browser, parentId, Int.MAX_VALUE, params)
        }
        return Futures.immediateFuture(LibraryResult.ofVoid(params))
    }

    override fun onUnsubscribe(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
    ): ListenableFuture<LibraryResult<Void>> {
        if (parentId == BrowseTree.CONTINUE_LISTENING) openContinueListening.closed(session, browser)
        return Futures.immediateFuture(LibraryResult.ofVoid())
    }

    private var rootWatch: Job? = null

    /**
     * Refreshes the root's tabs whenever Continue Listening comes or goes, from the first browser that subscribes to
     * them until the service ends. The refresh at sign-in runs before the listener's books have synced, and would
     * otherwise leave a car without the tab for the whole drive.
     */
    private fun keepRootCurrent(session: MediaLibrarySession) {
        if (rootWatch?.isActive == true) return
        rootWatch =
            serviceScope.launch {
                browseTree
                    .continueListeningShownChanges()
                    .catch { logger.warn(it) { "Stopped following Continue Listening for the car's tabs" } }
                    .collect { session.refreshNode(BrowseTree.ROOT) }
            }
    }

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        logger.debug { "onGetChildren: parentId=$parentId, page=$page, pageSize=$pageSize" }

        return answerBehindWall("GetChildren:$parentId") {
            val pageItems = paginate(browseTree.getChildren(parentId), page, pageSize)
            LibraryResult.ofItemList(ImmutableList.copyOf(pageItems), params)
        }
    }

    override fun onGetItem(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        logger.debug { "onGetItem: mediaId=$mediaId" }

        // Gated on the same predicate as the browse tree (#1245): resolving a single item is
        // another way into the library, and one that a head unit can reach from a cached mediaId
        // without walking the tree at all. Room is usually empty when genuinely signed out, so
        // this used to fail soft as "no such item" — an honest wall beats a silent dead end.
        return answerBehindWall("GetItem:$mediaId") {
            browseTree.getItem(mediaId)?.let { item -> LibraryResult.ofItem(item, null) }
                ?: LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
        }
    }

    // ========== Search ==========

    /**
     * LRU cache for search results.
     *
     * Bridges the gap between onSearch() and onGetSearchResult() in Media3's
     * async search pattern. Entries are removed after retrieval to prevent
     * memory leaks. Max size provides safety net for unretrieved results.
     */
    private val searchResultsCache =
        object : LinkedHashMap<String, List<MediaItem>>(
            MAX_SEARCH_CACHE_SIZE,
            0.75f,
            true, // access-order for LRU behavior
        ) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<MediaItem>>?) =
                size > MAX_SEARCH_CACHE_SIZE
        }

    /**
     * Handle search queries from Google Assistant / Android Auto.
     *
     * This is the primary entry point for voice commands like:
     * "Hey Google, play The Hobbit on ListenUp"
     *
     * The Media3 search flow:
     * 1. Google sends the query to onSearch()
     * 2. We resolve via VoiceIntentResolver and cache results
     * 3. Return LibraryResult.ofVoid() to accept the query
     * 4. Call notifySearchResultChanged() to signal results are ready
     * 5. Google calls onGetSearchResult() to retrieve results
     */
    override fun onSearch(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> {
        logger.info { "onSearch: query='$query'" }

        // Voice search is a third door into the library, so it carries the same gate (#1245).
        // Returning the typed error rather than zero results is what makes the refusal legible:
        // "no results for The Hobbit" reads as a missing book, not as a missing session.
        return CallbackToFutureAdapter.getFuture { completer ->
            serviceScope.launch {
                try {
                    if (shouldWallBrowse()) {
                        logger.debug { "onSearch: signed out — returning auth error" }
                        completer.set(LibraryResult.ofError(AutoBrowseErrors.signedOutError(context, copy)))
                        return@launch
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.error(e) { "Could not decide the sign-in for search: $query" }
                    completer.set(LibraryResult.ofError(LibraryResult.RESULT_ERROR_UNKNOWN))
                    return@launch
                }
                // Accept the query now; its results come via onGetSearchResult once ready.
                completer.set(LibraryResult.ofVoid())
                try {
                    val items = mediaResolver.search(query, params?.extras)
                    logger.info { "Search found ${items.size} items for query: $query" }

                    // Cache results for onGetSearchResult
                    searchResultsCache[query] = items

                    // Notify that search results are ready
                    session.notifySearchResultChanged(browser, query, items.size, params)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.error(e) { "Search failed for query: $query" }
                    // Still notify with 0 results on error
                    session.notifySearchResultChanged(browser, query, 0, params)
                }
            }
            "Search:$query"
        }
    }

    /**
     * Return cached search results.
     *
     * Called by Android Auto after we notify that search results are ready.
     * Removes cache entry after the last page is retrieved to prevent memory leaks.
     */
    override fun onGetSearchResult(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        logger.debug { "onGetSearchResult: query='$query', page=$page, pageSize=$pageSize" }

        // Gated alongside onSearch (#1245): the session can lapse between accepting a query and
        // the head unit collecting its results, and a stale cache entry must not outlive the
        // session that produced it.
        return answerBehindWall("GetSearchResult:$query") {
            LibraryResult.ofItemList(ImmutableList.copyOf(takeSearchPage(query, page, pageSize)), params)
        }
    }

    /**
     * Answers with what [load] finds, or with the sign-in wall if the listener is signed out, before the load or by the
     * time it ends.
     *
     * The second look is what keeps the wall up. Signing out clears the library first and the sign-in last, so a load
     * can begin signed in and end behind the wall, and Media3 takes any success as the end of the error the car shows.
     * [serviceScope] runs on the session's own thread, the main one, and nothing suspends between that look and the
     * answer, which Media3 applies there and then. So an answer from the library always lands before the wall's refresh
     * ([refreshAtWallChanges], which runs on the same thread), and the refresh has the last word.
     */
    private fun <T : Any> answerBehindWall(
        tag: String,
        load: suspend () -> LibraryResult<T>,
    ): ListenableFuture<LibraryResult<T>> =
        CallbackToFutureAdapter.getFuture { completer ->
            serviceScope.launch {
                try {
                    val answer = if (shouldWallBrowse()) null else load()
                    val isWalled = answer == null || shouldWallBrowse()
                    completer.set(
                        if (isWalled) LibraryResult.ofError(AutoBrowseErrors.signedOutError(context, copy)) else answer,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger.error(e) { "Could not answer $tag" }
                    completer.set(LibraryResult.ofError(LibraryResult.RESULT_ERROR_UNKNOWN))
                }
            }
            tag
        }

    /** One page of [query]'s cached results, dropping the cache entry once its last page is taken. */
    private fun takeSearchPage(
        query: String,
        page: Int,
        pageSize: Int,
    ): List<MediaItem> {
        val items = searchResultsCache[query].orEmpty()
        if (isLastPage(items, page, pageSize)) {
            searchResultsCache.remove(query)
            logger.debug { "Search cache cleared for query: $query" }
        }
        return paginate(items, page, pageSize)
    }

    /**
     * Whether a browse call answers with the sign-in wall rather than the library.
     *
     * Waits for the process's sign-in decision first: a car can start this service before anything else has decided
     * it, and an undecided sign-in never walls, so a signed-out listener's car used to show an empty library instead
     * of the prompt to sign in. All of a car's browses share one short wait, so it is always answered in time; a
     * sign-in still undecided when that runs out serves the library this device holds, and the wall goes up by itself
     * if the sign-in then turns out to be signed out. The decided state is read through [browseNeedsSignIn], the
     * predicate the wall's refresh is derived from, so the two never disagree.
     */
    private suspend fun shouldWallBrowse(): Boolean = browseNeedsSignIn(carSignIn.await())

    // ========== Playback Preparation ==========

    /**
     * Called when Android Auto adds media items to the queue.
     *
     * Resolves book IDs from media items and prepares full playback timeline via
     * [SessionMediaResolver.resolveMediaItems]. Also handles voice search via
     * `requestMetadata.searchQuery` (Media3 pattern). Refused as [answerStart] says.
     */
    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: List<MediaItem>,
    ): ListenableFuture<List<MediaItem>> {
        logger.info { "onAddMediaItems: ${mediaItems.size} items" }

        return answerStart(
            tag = "AddMediaItems",
            tellWhyNot = { mediaSession.sendError(controller, it) },
            resolve = { mediaResolver.resolveMediaItems(mediaItems) },
            answer = { it.items },
        )
    }

    /**
     * Called when a controller sets (rather than adds to) the media items — the path Auto's
     * tap-to-play and voice search actually take. Media3's default implementation delegates
     * to [onAddMediaItems] and echoes back the controller-provided [startIndex]/[startPositionMs]
     * verbatim; Auto never supplies either (`startIndex == C.INDEX_UNSET`), so without an
     * override here every book tapped in Auto's browse list started from position zero.
     *
     * [startIndex] `!= C.INDEX_UNSET` means the controller expressed explicit start intent —
     * that's the in-app [AndroidPlaybackController.setMediaQueue] path, which always supplies
     * one — so this branch preserves [startIndex]/[startPositionMs] verbatim, keeping that path
     * byte-identical to before this override existed.
     *
     * Otherwise (Auto tap-to-play / voice search), the start index/position is decided by
     * [autoStartPosition] — see its KDoc for the full contract. Refused as [answerStart] says.
     */
    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        logger.info { "onSetMediaItems: ${mediaItems.size} items, startIndex=$startIndex" }

        return answerStart(
            tag = "SetMediaItems",
            tellWhyNot = { mediaSession.sendError(controller, it) },
            resolve = { mediaResolver.resolveMediaItems(mediaItems) },
            answer = { it.becomeQueue(startIndex, startPositionMs, requestItemCount = mediaItems.size) },
        )
    }

    /**
     * Handle playback resumption from system UI.
     *
     * Called when user taps "Resume ListenUp" from Android Auto, Wear OS, or system
     * notifications after device reboot.
     *
     * This is the 3-arg overload — the 2-arg `onPlaybackResumption(mediaSession, controller)`
     * is the one that's deprecated (in favor of this one), not the reverse. [isForPlayback]
     * distinguishes why the system is asking: `false` means it only wants the item/metadata to
     * populate a resumption notification (e.g. right after a reboot), with no immediate
     * intention to start audio; `true` means the user actually pressed play and playback should
     * start once resolved.
     *
     * The first is always answered with nothing, for the reasons [asksWhatToResume] gives. It also gives the player
     * nothing, so preparing the book for it would leave the app sure the player holds one. Nobody pressed anything, so
     * it isn't explained, and a start in flight goes on.
     *
     * The second doesn't take the place of a start in flight either ([StartsInFlight.resumeWith]). Media3 asks for one
     * at every Play on an empty player, a Play right after a book was tapped included. It is cancelled, and Media3 then
     * presses Play on the player regardless, so the tapped book plays as soon as it is ready.
     */
    override fun onPlaybackResumption(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        isForPlayback: Boolean,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        logger.info { "Playback resumption requested (isForPlayback=$isForPlayback)" }
        if (!isForPlayback) {
            return Futures.immediateFailedFuture(IllegalStateException("No book is named ahead of a Play"))
        }

        return answerStart(
            tag = "PlaybackResumption",
            launchAnswer = startsInFlight::resumeWith,
            tellWhyNot = { mediaSession.sendError(controller, it) },
            resolve = { mediaResolver.resolveResumption() },
            answer = { it.becomeQueue(C.INDEX_UNSET, C.TIME_UNSET, requestItemCount = 1) },
        )
    }

    /**
     * Answers a request to start something with what [answer] makes of what [resolve] found, or refuses it.
     *
     * A refusal **fails** the future, never completes it with nothing: Media3 takes any success as the new queue, so an
     * empty one takes the loaded book off the car's screen, while a failure leaves the player as it was. The failure
     * carries no words to the listener (a legacy controller, as every head unit is, isn't even told of it), so the
     * reason follows through [tellWhyNot]. It follows rather than leads so that nothing about finding or sending the
     * words can hold up or lose the answer.
     *
     * The last request to name what to play wins ([StartsInFlight]), the app's own finished queue included: one still
     * being answered when it arrives is cancelled. [launchAnswer] is where a resumption, which names nothing, gives way
     * instead. A cancelled request's future ends cancelled, which Media3 takes as it does a failure, and nothing is
     * said, because it is no longer what the listener is waiting for.
     */
    private fun <T : Any> answerStart(
        tag: String,
        launchAnswer: (suspend CoroutineScope.() -> Unit) -> Job = startsInFlight::replaceWith,
        tellWhyNot: (SessionError) -> Unit,
        resolve: suspend () -> StartResolution,
        answer: (StartResolution.Ready) -> T,
    ): ListenableFuture<T> =
        CallbackToFutureAdapter.getFuture { completer ->
            val request =
                launchAnswer {
                    try {
                        when (val resolution = resolve()) {
                            is StartResolution.Ready -> {
                                completer.set(answer(resolution))
                            }

                            is StartResolution.Refused -> {
                                val reason = resolution.reason
                                completer.setException(IllegalStateException("$tag refused: $reason"))
                                if (reason is StartRefusal.Tellable) tellWhyNot(reason.toSessionError(copy))
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logger.error(e) { "Could not answer $tag" }
                        completer.setException(e)
                    }
                }
            // On completion, because a request cancelled before its turn on the thread never runs at all.
            val _ = request.invokeOnCompletion { cause -> if (cause is CancellationException) completer.setCancelled() }
            tag
        }

    /**
     * These items as the player's new queue, starting where [autoStartPosition] says.
     *
     * The queue is the prepared book's from here on. `currentBookId` is what every progress write is keyed on (and what
     * `PlayerSession` adopts), and no screen sees these starts to set it: a book started from Auto, the Assistant or a
     * media button used to save its position onto whatever the app happened to activate last.
     *
     * It is also what the player's audio counts as from here on ([PlayingParts.handOver]): Media3 gives the player these
     * items in this same call, and a request that was cancelled never gets here.
     */
    private fun StartResolution.Ready.becomeQueue(
        requestedStartIndex: Int,
        requestedStartPositionMs: Long,
        requestItemCount: Int,
    ): MediaSession.MediaItemsWithStartPosition {
        prepared?.let { playbackManager.activateBook(it.timeline.bookId) }
        val audioId = if (prepared == null) items.queuedAudioId else prepared.audioId
        audioId?.let { parts.handOver(it, silence = ::silencePlayer) }
        val [startIndex, startPositionMs] =
            autoStartPosition(
                requestedStartIndex = requestedStartIndex,
                requestedStartPositionMs = requestedStartPositionMs,
                requestItemCount = requestItemCount,
                resumeTimeline = prepared?.timeline,
                resumePositionMs = prepared?.resumePositionMs ?: 0L,
            )
        return MediaSession.MediaItemsWithStartPosition(items, startIndex, startPositionMs)
    }

    /** Pauses what plays or waits to, which the player reports at once. An empty player waits for these very items. */
    private fun silencePlayer() {
        transport.activeTransportPlayer()?.takeIf { it.playWhenReady && it.mediaItemCount > 0 }?.pause()
    }

    // ========== Custom Commands ==========

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> = Futures.immediateFuture(customCommandHandler.handle(customCommand, args))
}
