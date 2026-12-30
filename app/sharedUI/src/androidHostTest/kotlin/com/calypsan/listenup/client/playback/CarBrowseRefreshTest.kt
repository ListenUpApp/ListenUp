package com.calypsan.listenup.client.playback

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.os.Process
import android.service.media.MediaBrowserService
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.legacy.MediaBrowserCompat
import androidx.media3.session.legacy.MediaControllerCompat
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.automotive.BrowseTree
import com.calypsan.listenup.client.automotive.BrowseTreeProvider
import com.calypsan.listenup.client.automotive.CarSignIn
import com.calypsan.listenup.client.automotive.OpenContinueListening
import com.calypsan.listenup.client.automotive.refreshAfterFirstSync
import com.calypsan.listenup.client.automotive.refreshAtWallChanges
import com.calypsan.listenup.client.data.auth.SignInDecision
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.BookPartInProgress
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.Contributor
import com.calypsan.listenup.client.domain.model.LibraryShowcase
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.ContributorRepository
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.LoadedBookRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPreferences
import com.calypsan.listenup.client.domain.repository.RecentBooks
import com.calypsan.listenup.client.domain.repository.SearchRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.localization.SystemStringsHolder
import com.calypsan.listenup.client.testing.testFailedStartReasons
import com.calypsan.listenup.client.voice.VoiceIntentResolver
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.Timestamp
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.mock
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * What a car shows as the listener signs in and out on the phone, seen from the car: a real `MediaBrowserCompat`, the
 * client Android Auto is, subscribed to a real `MediaLibrarySession` through the media-browser binding.
 *
 * The session's callback alone can't show this. Media3 keeps a subscription only when the callback accepts it, and
 * drops `notifyChildrenChanged` for a node nobody is subscribed to without a word, so a refresh that reaches no car
 * looks exactly like one that does.
 */
@RunWith(RobolectricTestRunner::class)
class CarBrowseRefreshTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val signedIn = AuthState.Authenticated(UserId("u1"), SessionId("s1"))
    private val signedOut = AuthState.NeedsLogin(openRegistration = false)

    private val states = MutableStateFlow<AuthState>(AuthState.Initializing)
    private val inProgress = MutableStateFlow<List<ContinueListeningItem>>([])
    private val authors = MutableStateFlow([Contributor(id = ContributorId("a1"), name = "An Author")])
    private val firstSyncRunning = MutableStateFlow(false)
    private val home = InProgressHome(inProgress)
    private val books = mock<BookRepository>()
    private var decisions = 0

    private val auth =
        mock<AuthSession>().also { auth ->
            every { auth.authState } returns states
            everySuspend { auth.initializeAuthState() } calls { decisions++ }
        }
    private val carSignIn = CarSignIn(SignInDecision(auth, scope), states, scope)
    private val recentBooks = NamedBooks(inProgress)
    private val callback = sessionCallback()
    private val service = Robolectric.buildService(BrowsedService::class.java).create().get()

    init {
        service.session =
            MediaLibraryService.MediaLibrarySession
                .Builder(service, FakeExoPlayer(canAdvertiseSession = true), callback)
                .build()
        scope.launch { service.session.refreshAtWallChanges(states) }
        scope.launch { service.session.refreshAfterFirstSync(firstSyncRunning) }
    }

    @After
    fun release() {
        service.session.release()
        scope.cancel()
    }

    @Test
    fun `a car that started ListenUp with nobody signed in shows the library once they sign in`() {
        everySuspend { auth.initializeAuthState() } calls { states.value = signedOut }
        val car = connectedCar()
        car.open(BrowseTree.ROOT)
        car.open(BrowseTree.LIBRARY)
        car.shown shouldBe mapOf(BrowseTree.ROOT to WALL, BrowseTree.LIBRARY to WALL)

        states.value = signedIn
        idle()

        car.shown shouldBe mapOf(BrowseTree.ROOT to [BrowseTree.LIBRARY], BrowseTree.LIBRARY to LIBRARY_LISTS)
    }

    @Test
    fun `a car that connects with the sign-in screen already up shows the library once they sign in`() {
        states.value = signedOut
        idle()
        val car = connectedCar()
        car.open(BrowseTree.ROOT)
        car.shown shouldBe mapOf(BrowseTree.ROOT to WALL)

        states.value = signedIn
        idle()

        car.shown shouldBe mapOf(BrowseTree.ROOT to [BrowseTree.LIBRARY])
    }

    @Test
    fun `a car parked on a list is walled when the listener signs out and gets the list back when they sign in`() {
        states.value = signedIn
        idle()
        val car = connectedCar()
        val library =
            mapOf(
                BrowseTree.CONTINUE_LISTENING to [],
                BrowseTree.LIBRARY_DOWNLOADED to [],
                BrowseTree.LIBRARY_SERIES to [],
                BrowseTree.LIBRARY_AUTHORS to [BrowseTree.authorId("a1")],
            )
        library.keys.forEach { list -> car.open(list) }
        car.shown shouldBe library

        states.value = signedOut
        idle()
        car.shown shouldBe library.mapValues { WALL }

        states.value = signedIn
        idle()
        car.shown shouldBe library
    }

    // Signing out clears the library first and the sign-in last, so the root is asked for again on the way out, while
    // the listener still counts as signed in. Media3 takes that answer, if it is a success, as the end of the wall.
    @Test
    fun `a load that began signed in and ends behind the wall does not take the wall down`() {
        states.value = signedIn
        inProgress.value = [ContinueListeningItem.Ready("b1", book("b1"))]
        idle()
        val car = connectedCar()
        car.open(BrowseTree.ROOT)

        val load = home.holdLoads()
        inProgress.value = []
        idle()
        states.value = signedOut
        idle()
        car.shown shouldBe mapOf(BrowseTree.ROOT to WALL)
        val answers = car.answers

        load.complete(Unit)
        idle()

        car.answers shouldBeGreaterThan answers
        car.shown shouldBe mapOf(BrowseTree.ROOT to WALL)
    }

    @Test
    fun `a book looked up signed in and found behind the wall is not handed to the car`() {
        states.value = signedIn
        idle()
        val lookup = CompletableDeferred<Unit>()
        everySuspend { books.getBookListItem("b1") } calls {
            lookup.await()
            listItem("b1")
        }
        val car = connectedCar()
        val found = car.lookUp(BrowseTree.bookId("b1"))

        states.value = signedOut
        idle()
        lookup.complete(Unit)
        idle()

        found shouldBe [null]
    }

    // The refresh at sign-in finds no books yet, so the list a driver is looking at was left empty.
    @Test
    fun `a car parked on By Author at sign-in gets the authors once, when the first sync ends`() {
        authors.value = []
        states.value = signedOut
        idle()
        val car = connectedCar()
        car.open(BrowseTree.LIBRARY_AUTHORS)
        states.value = signedIn
        idle()
        car.shown shouldBe mapOf(BrowseTree.LIBRARY_AUTHORS to [])
        val answers = car.answers

        firstSyncRunning.value = true
        idle()
        listOf("a1", "a2").forEach { id ->
            authors.value += Contributor(id = ContributorId(id), name = "Author $id")
            idle()
        }
        car.answers shouldBe answers
        firstSyncRunning.value = false
        idle()

        car.shown shouldBe
            mapOf(BrowseTree.LIBRARY_AUTHORS to [BrowseTree.authorId("a1"), BrowseTree.authorId("a2")])
        car.answers shouldBe answers + 1
    }

    @Test
    fun `a car is not refreshed for a first sync that was over before anyone watched for its end`() {
        states.value = signedIn
        idle()
        val car = connectedCar()
        car.open(BrowseTree.LIBRARY_AUTHORS)
        val answers = car.answers

        scope.launch { service.session.refreshAfterFirstSync(MutableStateFlow(false)) }
        idle()

        car.answers shouldBe answers
    }

    // Signing in refreshes the root before the books have synced, so its tabs were settled without Continue Listening.
    @Test
    fun `the root gains Continue Listening when a book is in progress and loses it when none is`() {
        states.value = signedIn
        idle()
        val car = connectedCar()
        car.open(BrowseTree.ROOT)
        car.shown shouldBe mapOf(BrowseTree.ROOT to [BrowseTree.LIBRARY])

        inProgress.value = [ContinueListeningItem.Loading("b1")]
        idle()
        car.shown shouldBe mapOf(BrowseTree.ROOT to [BrowseTree.LIBRARY])

        inProgress.value = [ContinueListeningItem.Ready("b1", book("b1"))]
        idle()
        car.shown shouldBe mapOf(BrowseTree.ROOT to [BrowseTree.CONTINUE_LISTENING, BrowseTree.LIBRARY])

        val answers = car.answers
        inProgress.value = [ContinueListeningItem.Ready("b2", book("b2"))]
        idle()
        car.answers shouldBe answers

        inProgress.value = []
        idle()
        car.shown shouldBe mapOf(BrowseTree.ROOT to [BrowseTree.LIBRARY])
    }

    @Test
    fun `a car parked on Continue Listening is given the next story of a book, and not each step within one`() {
        states.value = signedIn
        inProgress.value = [inStory("The Snow Queen", percent = 98)]
        idle()
        val car = connectedCar()
        car.open(BrowseTree.CONTINUE_LISTENING)
        val answers = car.answers

        inProgress.value = [inStory("The Snow Queen", percent = 99)]
        idle()
        car.answers shouldBe answers

        inProgress.value = [inStory("The Tin Soldier", percent = 1)]
        idle()
        car.answers shouldBe answers + 1
    }

    @Test
    fun `the recent books are followed only while a car has Continue Listening open`() {
        states.value = signedIn
        idle()
        val car = connectedCar()
        car.open(BrowseTree.ROOT)
        recentBooks.followers shouldBe 0

        car.open(BrowseTree.CONTINUE_LISTENING)
        idle()
        recentBooks.followers shouldBe 1

        car.close(BrowseTree.CONTINUE_LISTENING)
        idle()
        recentBooks.followers shouldBe 0
    }

    private fun inStory(
        name: String,
        percent: Int,
    ) = ContinueListeningItem.Ready(
        "b1",
        book("b1").copy(part = BookPartInProgress(BookPart(name, name), percent = percent, remainingMs = 60_000L)),
    )

    // A Media3 browser is sent nothing as it subscribes: being told the children changed is what makes it ask.
    @Test
    fun `a Media3 browser is told to ask for the children as it subscribes, signed in or not`() {
        states.value = signedOut
        idle()
        val told = mutableListOf<String>()
        val connecting =
            MediaBrowser
                .Builder(context, service.session.token)
                .setListener(
                    object : MediaBrowser.Listener {
                        override fun onChildrenChanged(
                            browser: MediaBrowser,
                            parentId: String,
                            itemCount: Int,
                            params: MediaLibraryService.LibraryParams?,
                        ) {
                            told += parentId
                        }
                    },
                ).buildAsync()
        idle()
        val browser = connecting.get()

        val subscribing = browser.subscribe(BrowseTree.ROOT, null)
        idle()

        subscribing.get().resultCode shouldBe LibraryResult.RESULT_SUCCESS
        told shouldBe [BrowseTree.ROOT]
        browser.release()
    }

    @Test
    fun `an author's books can be subscribed to, and an id the tree doesn't know can't`() {
        states.value = signedOut
        idle()
        val car = connectedCar()
        car.open(BrowseTree.authorId("a1"))
        car.open("/__bookmarks__")
        car.open(BrowseTree.bookId("b1"))

        service.session.getSubscribedControllers(BrowseTree.authorId("a1")) shouldHaveSize 1
        service.session.getSubscribedControllers("/__bookmarks__").shouldBeEmpty()
        service.session.getSubscribedControllers(BrowseTree.bookId("b1")).shouldBeEmpty()
    }

    @Test
    fun `the app's own controller leaving does not stop the sign-in being tried for a car, and the car leaving does`() {
        scope.launch { val _ = carSignIn.await() }
        triesInAMinute() shouldBeGreaterThan 1

        callback.onDisconnected(service.session, controllerOf(context.packageName, Process.myUid()))
        triesInAMinute() shouldBeGreaterThan 1

        callback.onDisconnected(service.session, controllerOf("com.google.android.projection.gearhead", uid = 1))
        triesInAMinute() shouldBe 0
    }

    @Test
    fun `a car browsing is a car here, and any other browser is not`() {
        askForRoot(controllerOf("com.android.systemui", uid = 1))
        carSignIn.isCarHere shouldBe false

        askForRoot(controllerOf("com.google.android.projection.gearhead", uid = 1))
        carSignIn.isCarHere shouldBe true
    }

    private fun askForRoot(browser: MediaSession.ControllerInfo) {
        callback.onGetLibraryRoot(service.session, browser, null).get().resultCode shouldBe LibraryResult.RESULT_SUCCESS
    }

    private fun triesInAMinute(): Int {
        val before = decisions
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.MINUTES)
        return decisions - before
    }

    private fun connectedCar(): Car {
        val component = ComponentName(context, BrowsedService::class.java)
        val binder = service.onBind(Intent(MediaBrowserService.SERVICE_INTERFACE))
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .setComponentNameAndServiceForBindService(component, binder)
        return Car(context, component).also { car ->
            car.connect()
            idle()
            car.isConnected shouldBe true
        }
    }

    /** A Media3 (not legacy) controller of [packageName], as one that disconnects is reported. */
    private fun controllerOf(
        packageName: String,
        uid: Int,
    ): MediaSession.ControllerInfo =
        MediaSession.ControllerInfo.createTestOnlyControllerInfo(
            packageName,
            // pid =
            0,
            uid,
            // libraryVersion =
            1_011_001_300,
            // interfaceVersion =
            1,
            // trusted =
            true,
            Bundle.EMPTY,
            // isPackageNameVerified =
            true,
        )

    private fun sessionCallback(): ListenUpSessionCallback {
        val series = mock<SeriesRepository>().also { every { it.observeAll() } returns flowOf([]) }
        val inbox = mock<InboxRepository>().also { every { it.observeHeldBookIds() } returns flowOf(emptySet()) }
        val preferences =
            mock<PlaybackPreferences>().also { preferences ->
                every { preferences.observeDefaultSkipForwardSec() } returns flowOf(30)
                every { preferences.observeDefaultSkipBackwardSec() } returns flowOf(10)
            }
        val tree =
            BrowseTreeProvider(
                homeRepository = home,
                bookRepository = books,
                seriesRepository = series,
                contributorRepository =
                    mock<ContributorRepository>().also { contributors ->
                        every { contributors.observeAll() } returns authors
                    },
                downloadRepository =
                    mock<DownloadRepository>().also { every { it.observeDownloadedBooks() } returns flowOf([]) },
                inboxRepository = inbox,
                packageName = context.packageName,
                strings = SystemStringsHolder(),
            )
        return ListenUpSessionCallback(
            context = context,
            playbackManager = mock<PlaybackManager>(),
            browseTree = tree,
            mediaResolver =
                SessionMediaResolver(
                    playbackManager = mock<PlaybackManager>(),
                    browseTreeProvider = tree,
                    voiceIntentResolver = VoiceIntentResolver(mock<SearchRepository>(), home, series, books, inbox),
                    homeRepository = home,
                    loadedBookRepository = mock<LoadedBookRepository>(),
                    transport = mock<PlaybackTransport>(),
                    failedStartReasons = testFailedStartReasons(),
                ),
            carSignIn = carSignIn,
            openContinueListening = OpenContinueListening(recentBooks, scope),
            serviceScope = scope,
            transport = mock<PlaybackTransport>(),
            parts = PlayingParts(),
            uriPermissionGranter = { _, _ -> },
            strings = SystemStringsHolder(),
            skipIntervals = SkipIntervalsHolder(preferences),
        )
    }

    private fun book(id: String) =
        ContinueListeningBook(
            bookId = id,
            title = "A Book",
            authorNames = "An Author",
            coverPath = null,
            currentPositionMs = 3_600_000L,
            totalDurationMs = 7_200_000L,
            narratorNames = null,
            lastPlayedAtMs = 1_704_067_200_000L,
            isDownloaded = false,
        )

    private fun listItem(id: String) =
        BookListItem(
            id = BookId(id),
            libraryId = LibraryId("l1"),
            folderId = FolderId("f1"),
            title = "A Book",
            authors = [],
            narrators = [],
            duration = 7_200_000L,
            coverPath = null,
            addedAt = Timestamp(0L),
            updatedAt = Timestamp(0L),
        )

    private companion object {
        /** What a car shows for a node it was refused: nothing of the library. */
        val WALL: List<String>? = null

        val LIBRARY_LISTS =
            [BrowseTree.LIBRARY_DOWNLOADED, BrowseTree.LIBRARY_SERIES, BrowseTree.LIBRARY_AUTHORS]
    }
}

private fun idle() = shadowOf(Looper.getMainLooper()).idle()

/** A library service over a session the test builds: [PlaybackService] without its player and its graph. */
internal class BrowsedService : MediaLibraryService() {
    lateinit var session: MediaLibrarySession

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession = session
}

/** A head unit: it opens nodes, keeps each one subscribed, and shows whatever it was last told for each. */
internal class Car(
    context: Context,
    service: ComponentName,
) {
    private val browser = MediaBrowserCompat(context, service, MediaBrowserCompat.ConnectionCallback(), null)

    /** The children last shown for each opened node, or null where the last answer was an error. */
    val shown = mutableMapOf<String, List<String>?>()

    /** How many answers have arrived in all. */
    var answers = 0
        private set

    val isConnected get() = browser.isConnected

    /** What the car's screen says in place of a library, or null while there is nothing to say. */
    fun message(context: Context): String? = MediaControllerCompat(context, browser.sessionToken).playbackState?.errorMessage?.toString()

    fun close(node: String) = browser.unsubscribe(node)

    fun connect() = browser.connect()

    /** Looks [id] up, as the car does to resume one it remembers. The titles found, null for an error, as they arrive. */
    fun lookUp(id: String): List<String?> {
        val found = mutableListOf<String?>()
        browser.getItem(
            id,
            object : MediaBrowserCompat.ItemCallback() {
                override fun onItemLoaded(item: MediaBrowserCompat.MediaItem?) {
                    found += item?.description?.title?.toString()
                }

                override fun onError(itemId: String) {
                    found += null
                }
            },
        )
        idle()
        return found
    }

    fun open(node: String) {
        browser.subscribe(
            node,
            Bundle.EMPTY,
            object : MediaBrowserCompat.SubscriptionCallback() {
                override fun onChildrenLoaded(
                    parentId: String?,
                    children: List<MediaBrowserCompat.MediaItem>?,
                    options: Bundle?,
                ) {
                    answers++
                    shown[node] = children?.mapNotNull { it.mediaId }
                }

                override fun onError(
                    parentId: String?,
                    options: Bundle?,
                ) {
                    answers++
                    shown[node] = null
                }
            },
        )
        idle()
    }
}

/** The books of [items], told of again once one is called something else, as [RecentBooks] has it. */
private class NamedBooks(
    private val items: Flow<List<ContinueListeningItem>>,
) : RecentBooks {
    /** How many follow them now. */
    var followers = 0
        private set

    override fun observe(limit: Int): Flow<List<ContinueListeningBook>> =
        items
            .map { shelf -> shelf.filterIsInstance<ContinueListeningItem.Ready>().map { it.book } }
            .distinctUntilChangedBy { books -> books.map { it.shownTitle } }
            .onStart { followers++ }
            .onCompletion { followers-- }
}

/** Continue Listening as [items] has it; the rest of Home is never read. */
private class InProgressHome(
    private val items: MutableStateFlow<List<ContinueListeningItem>>,
) : HomeRepository {
    private var hold: CompletableDeferred<Unit>? = null

    /** Holds every read from now on until the returned hold is completed. */
    fun holdLoads(): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { hold = it }

    override suspend fun getContinueListening(limit: Int): AppResult<List<ContinueListeningBook>> {
        val ready = items.value.filterIsInstance<ContinueListeningItem.Ready>()
        hold?.await()
        return AppResult.Success(ready.map { it.book }.take(limit))
    }

    override fun observeContinueListening(limit: Int): Flow<List<ContinueListeningItem>> = items.map { it.take(limit) }

    override fun observeLibraryShowcase(coverLimit: Int): Flow<LibraryShowcase> = emptyFlow()
}
