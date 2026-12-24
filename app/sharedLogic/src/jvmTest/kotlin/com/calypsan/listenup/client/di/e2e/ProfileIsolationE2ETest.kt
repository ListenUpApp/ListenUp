package com.calypsan.listenup.client.di.e2e

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.assistant.AssistantQueries
import com.calypsan.listenup.client.assistant.AssistantReadiness
import com.calypsan.listenup.client.assistant.AssistantSignIn
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.profile.ProfileGraphs
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.profile.ProfileId
import com.calypsan.listenup.client.data.profile.ProfileRegistry
import com.calypsan.listenup.client.data.profile.ProfileSwitcher
import com.calypsan.listenup.client.data.profile.ProfileUi
import com.calypsan.listenup.client.di.assistantCoreModule
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.CollectionRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.SearchRepository
import com.calypsan.listenup.client.presentation.nowlistening.NowListening
import com.calypsan.listenup.client.presentation.nowlistening.ObserveNowListening
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import org.koin.core.KoinApplication
import org.koin.dsl.module
import java.nio.file.Files
import kotlin.time.Duration.Companion.seconds

private const val SECRET = "secret-book"
private const val SHARED = "shared-book"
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

                switcher.switchTo(ben) shouldBe true
                current.signIn("ben")
                current.awaitBook(SHARED)
                current.whereTheSecretShows().shouldBeEmpty()

                repeat(2) {
                    switcher.switchTo(ProfileHome.Original) shouldBe true
                    current.whereTheSecretShows().size shouldBe PLACES

                    switcher.switchTo(ben) shouldBe true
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

                switcher.switchTo(ben) shouldBe true

                current.whereTheSecretShows().shouldNotBeEmpty()
            }
        }
    })

/** The app on one device: its real switcher over whole client graphs, with no screens to put away. */
private class Turns(
    private val device: ProfileDevice,
    private val url: String,
    private val homeOf: (ProfileHome) -> ProfileHome,
    scope: CoroutineScope,
) : ProfileGraphs {
    lateinit var current: KoinApplication
        private set

    val switcher =
        ProfileSwitcher(
            registry = ProfileRegistry(Path(Files.createTempDirectory("turns-").toString())).apply { add(ben) },
            graphs = this,
            ui =
                object : ProfileUi {
                    override suspend fun leave() = Unit

                    override suspend fun enter() = Unit
                },
            scope = scope,
        )

    override suspend fun open(home: ProfileHome) {
        current = device.open(homeOf(home), url)
        val signIn = module { single<AssistantSignIn> { get<AssistantReadiness>() } }
        current.koin.loadModules([assistantCoreModule, signIn])
        current.koin.get<AuthSession>().initializeAuthState()
    }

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
        turns.open(ProfileHome.Original)
        try {
            turns.block()
        } finally {
            turns.close()
            scope.cancel()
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
    val now = System.currentTimeMillis()
    koin.get<ListenUpDatabase>().playbackPositionDao().save(
        PlaybackPositionEntity(
            bookId = BookId(SECRET),
            positionMs = 600_000L,
            playbackSpeed = 1f,
            updatedAt = now,
            lastPlayedAt = now,
            startedAt = now,
        ),
    )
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
