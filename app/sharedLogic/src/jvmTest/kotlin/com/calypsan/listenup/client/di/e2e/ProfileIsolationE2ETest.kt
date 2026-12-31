package com.calypsan.listenup.client.di.e2e

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.assistant.AssistantQueries
import com.calypsan.listenup.client.assistant.AssistantReadiness
import com.calypsan.listenup.client.assistant.AssistantSignIn
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.profile.DeviceStage
import com.calypsan.listenup.client.data.profile.newPinRecord
import com.calypsan.listenup.client.data.profile.ProfileSecureStorage
import com.calypsan.listenup.client.data.profile.ProfilePinLock
import com.calypsan.listenup.client.data.profile.DeviceAnswer
import com.calypsan.listenup.client.data.profile.ProfileAccount
import com.calypsan.listenup.client.data.profile.ProfileEraser
import com.calypsan.listenup.client.data.profile.ProfileGraphs
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.profile.ProfileId
import com.calypsan.listenup.client.data.profile.ProfilePhotos
import com.calypsan.listenup.client.data.profile.ProfileRegistry
import com.calypsan.listenup.client.data.profile.ProfileUi
import com.calypsan.listenup.client.data.profile.SharedDevice
import com.calypsan.listenup.client.di.KoinProfileAccount
import com.calypsan.listenup.client.di.PLAYER_SCOPE
import com.calypsan.listenup.client.di.assistantCoreModule
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.CollectionRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.SearchRepository
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.playback.JumpUndo
import com.calypsan.listenup.client.playback.PlaceJump
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.client.presentation.nowlistening.NowListening
import com.calypsan.listenup.client.presentation.nowlistening.ObserveNowListening
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import org.koin.core.KoinApplication
import org.koin.core.qualifier.named
import org.koin.dsl.module
import java.nio.file.Files
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job

private const val SECRET = "secret-book"
private const val SHARED = "shared-book"

/** As long as [ProfileServer] makes its books. */
private const val BOOK_MS = 3_600_000L
private const val ANNAS_PLACE = 600_000L
private const val BENS_PLACE = 1_800_000L
private const val JUMPED_TO = 1_200_000L
private const val SAVES_AHEAD = 1_000
private val ben = ProfileHome.Own(ProfileId("ben"))

/**
 * The promise profiles make: one person's hidden book never shows up anywhere for the next.
 *
 * Anna runs the server and keeps one book in a collection of her own. She and Ben then take turns on one device,
 * through the real switcher, client, database files and server.
 */
class ProfileIsolationE2ETest :
    FunSpec({
        val server = autoClose(ProfileServer())

        beforeSpec {
            server.addBook(SECRET, "The Hidden Diary")
            server.addBook(SHARED, "The Open Road")
            ProfileDevice().use { device ->
                device.use(ProfileHome.Original, server.url) {
                    koin.get<AuthRepository>().setup(person("anna")).shouldBeInstanceOf<AppResult.Success<*>>()
                    signIn("anna")
                    val collections = koin.get<CollectionRepository>()
                    val hidden = checkNotNull(collections.create(server.libraryId(), "Only mine").successOrNull())
                    collections.addBook(hidden.id, SECRET) shouldBe AppResult.Success(true)
                    koin.get<AuthRepository>().register(person("ben")).shouldBeInstanceOf<AppResult.Success<*>>()
                }
            }
        }

        test("a hidden book never shows for the next person, however often they take turns") {
            onOneDevice(server.url, homeOf = { it }) {
                current.signIn("anna")
                current.readTheSecretBook()
                current.whereTheSecretShows().size shouldBe PLACES

                switchTo(ben) shouldBe true
                current.signIn("ben")
                current.awaitBook(SHARED)
                current.whereTheSecretShows().shouldBeEmpty()

                repeat(2) {
                    switchTo(ProfileHome.Original) shouldBe true
                    current.whereTheSecretShows().size shouldBe PLACES

                    switchTo(ben) shouldBe true
                    current.whereTheSecretShows().shouldBeEmpty()
                    current.comeBack()
                    current.awaitBook(SHARED)
                    current.whereTheSecretShows().shouldBeEmpty()
                }
            }
        }

        test("control: were both given one home, the check above would see it") {
            onOneDevice(server.url, homeOf = { ProfileHome.Original }) {
                current.signIn("anna")
                current.readTheSecretBook()

                switchTo(ben) shouldBe true

                current.whereTheSecretShows().shouldNotBeEmpty()
            }
        }

        test("an Undo offered to one person can't move the next one's place, and its jump stands for them") {
            onOneDevice(server.url, homeOf = { it }) {
                current.signIn("anna")
                current.awaitBook(SHARED)
                current.leavePlace(SHARED, ANNAS_PLACE)
                val undo = current.jump(SHARED, JUMPED_TO)
                val annasPlayer = current.koin.get<ProgressTracker>()
                annasPlayer.onPlaybackStarted(BookId(SHARED), JUMPED_TO, 1f, BOOK_MS)
                annasPlayer.places.awaitWaiting()
                undo.canUndo() shouldBe true

                switchTo(ben) shouldBe true
                current.signIn("ben")
                current.awaitBook(SHARED)
                current.place(SHARED) shouldNotBe JUMPED_TO
                current.leavePlace(SHARED, BENS_PLACE)

                undo.undo()
                annasPlayer.onPositionUpdate(BookId(SHARED), JUMPED_TO + 5_000L, 1f)
                annasPlayer.places.awaitWaiting()
                current.place(SHARED) shouldBe BENS_PLACE
                val bensPlayer = current.koin.get<ProgressTracker>()
                bensPlayer.onPlaybackStarted(BookId(SHARED), BENS_PLACE, 1f, BOOK_MS)
                bensPlayer.places.awaitWaiting()
                bensPlayer.onPositionUpdate(BookId(SHARED), BENS_PLACE + 1_000L, 1f)
                bensPlayer.places.awaitWaiting()
                current.place(SHARED) shouldBe BENS_PLACE + 1_000L

                switchTo(ProfileHome.Original) shouldBe true
                current.place(SHARED) shouldBe JUMPED_TO
            }
        }

        test("an Undo pressed just before the switch has taken its jump back when its owner returns") {
            onOneDevice(server.url, homeOf = { it }) {
                current.signIn("anna")
                current.awaitBook(SHARED)
                current.leavePlace(SHARED, ANNAS_PLACE)
                // Out of reach of the server nothing is sent on closing, so nothing else gives the undo time to land.
                current.koin.get<SyncRepository>().disconnect()
                val undo = current.jump(SHARED, JUMPED_TO)
                val player = current.koin.get<ProgressTracker>()
                player.onPlaybackStarted(BookId(SHARED), JUMPED_TO, 1f, BOOK_MS)
                // Enough saves ahead of it that the undo is still waiting as the profile closes.
                repeat(SAVES_AHEAD) { player.onPositionUpdate(BookId(SHARED), JUMPED_TO + it * 1_000L, 1f) }
                undo.undo()

                switchTo(ben) shouldBe true
                switchTo(ProfileHome.Original) shouldBe true

                current.place(SHARED) shouldBe ANNAS_PLACE
            }
        }

        test("a save still waiting at the switch is there when its owner returns") {
            onOneDevice(server.url, homeOf = { it }) {
                current.signIn("anna")
                current.awaitBook(SHARED)
                current.koin.get<SyncRepository>().disconnect()
                val player = current.koin.get<ProgressTracker>()
                player.onPlaybackStarted(BookId(SHARED), ANNAS_PLACE, 1f, BOOK_MS)
                repeat(SAVES_AHEAD) { player.onPositionUpdate(BookId(SHARED), ANNAS_PLACE + it, 1f) }
                player.onPlaybackPaused(BookId(SHARED), JUMPED_TO, 1f, BOOK_MS)

                switchTo(ben) shouldBe true
                switchTo(ProfileHome.Original) shouldBe true

                current.place(SHARED) shouldBe JUMPED_TO
            }
        }

        test("a finish its reader could still take back at the switch is theirs when they return, and only theirs") {
            onOneDevice(server.url, homeOf = { it }) {
                current.signIn("anna")
                current.awaitBook(SHARED)
                current.koin.get<SyncRepository>().disconnect()
                current.leavePlace(SHARED, ANNAS_PLACE)
                current.holdFinish(SHARED)

                switchTo(ben) shouldBe true
                switchTo(ProfileHome.Original) shouldBe true

                current.koin
                    .get<PlaybackPositionRepository>()
                    .get(BookId(SHARED))
                    .shouldBeInstanceOf<AppResult.Success<PlaybackPosition?>>()
                    .data
                    ?.isFinished shouldBe true
            }
        }
    })

/** The app on one device: its real switcher over whole client graphs, with no screens to put away. */
private const val TURNS_PIN = "1111"

private class Turns(
    private val device: ProfileDevice,
    private val url: String,
    private val homeOf: (ProfileHome) -> ProfileHome,
    scope: CoroutineScope,
) : ProfileGraphs {
    lateinit var current: KoinApplication
        private set

    private val folder = Path(Files.createTempDirectory("turns-").toString())

    private val registry = ProfileRegistry(folder).apply { add(ben) }

    private val sharedDevice =
        SharedDevice(
            registry = registry,
            graphs = this,
            ui =
                object : ProfileUi {
                    override suspend fun leave() = Unit

                    override suspend fun enter(stage: DeviceStage) = Unit
                },
            storage = device.keychain,
            eraser = ProfileEraser(folder, device.keychain, Path(folder, "listenup.db")),
            photos = ProfilePhotos(folder, registry),
            scope = scope,
            openAtStart = ProfileHome.Original,
        )

    /** Goes to [home] as its person would, by PIN. It is put there just before, for syncing brings the account's own. */
    suspend fun switchTo(home: ProfileHome): Boolean {
        ProfilePinLock(ProfileSecureStorage(device.keychain, home)).keep(newPinRecord(TURNS_PIN))
        return sharedDevice.showList() == DeviceAnswer.Done && sharedDevice.open(home, TURNS_PIN) == DeviceAnswer.Done
    }

    override suspend fun open(home: ProfileHome): ProfileAccount {
        current = device.open(homeOf(home), url)
        val signIn = module { single<AssistantSignIn> { get<AssistantReadiness>() } }
        current.koin.loadModules([assistantCoreModule, signIn])
        current.koin.get<AuthSession>().initializeAuthState()
        return account()
    }

    override fun account() = KoinProfileAccount(current.koin)

    override suspend fun close() = device.close(current)
}

private suspend fun onOneDevice(
    url: String,
    homeOf: (ProfileHome) -> ProfileHome,
    block: suspend Turns.() -> Unit,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    ProfileDevice().use { device ->
        val turns = Turns(device, url, homeOf, scope)
        val _ = turns.open(ProfileHome.Original)
        try {
            turns.block()
        } finally {
            // The device follows whose library is open, in the database that is about to close.
            scope.coroutineContext.job.cancelAndJoin()
            turns.close()
        }
    }
}

private suspend fun KoinApplication.awaitBook(id: String) {
    withTimeout(15.seconds) {
        koin.get<BookRepository>().observeBookListItems().first { books -> books.any { it.id.value == id } }
    }
}

/** Leaves the traces a book leaves once someone has listened to it. */
private suspend fun KoinApplication.readTheSecretBook() {
    awaitBook(SECRET)
    koin.get<ImageStorage>().saveCover(BookId(SECRET), ByteArray(8)).shouldBeInstanceOf<AppResult.Success<*>>()
    leavePlace(SECRET, 600_000L)
}

/** The place this profile's own listener has in the book. */
private suspend fun KoinApplication.leavePlace(
    id: String,
    positionMs: Long,
) {
    val now = System.currentTimeMillis()
    koin.get<ListenUpDatabase>().playbackPositionDao().save(
        PlaybackPositionEntity(
            bookId = BookId(id),
            positionMs = positionMs,
            playbackSpeed = 1f,
            updatedAt = now,
            lastPlayedAt = now,
            startedAt = now,
        ),
    )
}

private suspend fun KoinApplication.place(id: String): Long? =
    koin
        .get<ListenUpDatabase>()
        .playbackPositionDao()
        .get(BookId(id))
        ?.positionMs

/** Jumps as the history screen does: on the player's own thread. */
private suspend fun KoinApplication.jump(
    id: String,
    toMs: Long,
): JumpUndo {
    val player = koin.get<CoroutineScope>(named(PLAYER_SCOPE)).coroutineContext.minusKey(Job)
    return withContext(player) { koin.get<PlaceJump>().jump(BookId(id), toMs) }
}

/** How many places [whereTheSecretShows] looks in. */
private const val PLACES = 8

/** Every place on the device that would give the hidden book away to whoever holds it. */
private suspend fun KoinApplication.whereTheSecretShows(): List<String> {
    val assistant = koin.get<AssistantQueries>()
    val search = koin.get<SearchRepository>().search("Hidden").successOrNull()
    val listening =
        withTimeout(15.seconds) { koin.get<ObserveNowListening>()().first { it !is NowListening.SignedOut } }
    return listOfNotNull(
        "library".takeIf {
            koin
                .get<BookRepository>()
                .observeBookListItems()
                .first()
                .any { book -> book.id.value == SECRET }
        },
        "search".takeIf { search?.hits.orEmpty().any { hit -> hit.id == SECRET } },
        "Home".takeIf {
            koin
                .get<HomeRepository>()
                .getContinueListening()
                .successOrNull()
                .orEmpty()
                .any { book -> book.bookId == SECRET }
        },
        "widgets".takeIf { listening is NowListening.Listening && listening.book.bookId == SECRET },
        "assistant search".takeIf {
            assistant
                .search("Hidden")
                .successOrNull()
                .orEmpty()
                .any { book -> book.id.value == SECRET }
        },
        "assistant's Continue Listening".takeIf {
            assistant
                .continueListening(null)
                .successOrNull()
                .orEmpty()
                .any { book -> book.bookId == SECRET }
        },
        "covers on disk".takeIf { koin.get<ImageStorage>().exists(BookId(SECRET)) },
        "database".takeIf { koin.get<ListenUpDatabase>().bookDao().getById(BookId(SECRET)) != null },
    )
}

private fun <T> AppResult<T>.successOrNull(): T? = (this as? AppResult.Success)?.data

/** Marks [bookId] as finished on the page where that can be taken back. */
private fun KoinApplication.holdFinish(bookId: String) =
    koin.get<ProgressTracker>().heldFinish.hold(BookId(bookId)) {
        koin.get<PlaybackPositionRepository>().markComplete(BookId(bookId)).shouldBeInstanceOf<AppResult.Success<Unit>>()
    }
