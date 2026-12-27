package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.api.UserPreferencesService
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.BookMutation
import com.calypsan.listenup.api.dto.BookUpdate
import com.calypsan.listenup.api.dto.ChapterInput
import com.calypsan.listenup.api.dto.ContributorMutation
import com.calypsan.listenup.api.dto.ContributorUpdate
import com.calypsan.listenup.api.dto.image.ImageFrame
import com.calypsan.listenup.api.dto.image.ImageFraming
import com.calypsan.listenup.api.dto.RecordPositionRequest
import com.calypsan.listenup.api.dto.preferences.BedtimePreferencesDto
import com.calypsan.listenup.api.dto.preferences.UpdateUserPreferencesRequest
import com.calypsan.listenup.api.dto.preferences.UserPreferencesDto
import com.calypsan.listenup.api.dto.profile.UpdateProfileRequest
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.connection.ServerAbilities
import com.calypsan.listenup.client.data.local.db.ContributorEntity
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.PublicProfileEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.data.repository.UserPreferencesRepositoryImpl
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannel
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.data.sync.domains.RefreshedDomainRouter
import com.calypsan.listenup.client.data.sync.domains.preferencesDomain
import com.calypsan.listenup.client.playback.BedtimeSettings
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.client.test.fake.serverRunning
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.domain.stats.StatsTimeZone
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

private const val DAY = 86_400_000L

/** A real queue over a real database, whose sender keeps what reaches the server instead of sending it. */
private class WaitingEdits(
    abilities: ServerAbilities?,
) {
    val db: ListenUpDatabase = createInMemoryTestDatabase()
    val server = FakeServerSupport(abilities)
    val sent = mutableListOf<PendingOperation>()
    var answer: AppResult<Unit> = AppResult.Success(Unit)
    val queue =
        PendingOperationQueue(
            dao = db.pendingOperationV2Dao(),
            sender = { op -> answer.also { sent += op } },
            transactionRunner = RoomTransactionRunner(db),
            fitter =
                ServerOutboxEditFitter(
                    server = server,
                    contributorDao = db.contributorDao(),
                    publicProfileDao = db.publicProfileDao(),
                    positionDao = db.playbackPositionDao(),
                    timeZone = { TimeZone.UTC },
                ),
        )

    suspend fun <T : Any> waiting(
        channel: OutboxChannel<T>,
        entityId: String,
        payload: T,
        op: OpKind = OpKind.Update,
    ) {
        val _ =
            queue.enqueue(
                channel = channel,
                entityId = entityId,
                op = op,
                payload = contractJson.encodeToString(channel.serializer, payload),
                ownerUserId = "u1",
            )
    }

    fun <T : Any> sentOn(channel: OutboxChannel<T>): List<T> =
        sent.filter { it.domainName == channel.name }.map { contractJson.decodeFromString(channel.serializer, it.payload) }

    suspend fun stillWaiting() = db.pendingOperationV2Dao().nextDispatchable(maxAttempts = 5)

    suspend fun owedRereads() = queue.pendingHeals().map { it.entity.domainName }
}

private fun edits(
    abilities: ServerAbilities?,
    block: suspend WaitingEdits.() -> Unit,
) = runTest {
    val edits = WaitingEdits(abilities)
    try {
        edits.block()
    } finally {
        edits.db.close()
    }
}

private val OLD = serverRunning("0.9.1")
private val FRAME = ImageFraming("abc", ImageFrame(0.5, 0.2, 1.5))

class ServerOutboxEditFitterTest :
    FunSpec({
        test("a waiting setting the server can't keep is dropped, never sent empty, and read again") {
            [
                UpdateUserPreferencesRequest(bedtime = BedtimePreferencesDto(enabled = true)),
                UpdateUserPreferencesRequest(statsTimeZone = StatsTimeZone.Manual("Asia/Tokyo")),
                UpdateUserPreferencesRequest(clearDefaultSleepTimer = true),
            ].forEach { patch ->
                edits(OLD) {
                    waiting(OutboxChannels.Preferences, "u1", patch)

                    queue.drain().sent shouldBe 0

                    sent.shouldBeEmpty()
                    stillWaiting().shouldBeEmpty()
                    owedRereads() shouldContainExactly ["preferences"]
                }
            }
        }

        test("the settings beside it are still sent") {
            edits(OLD) {
                waiting(
                    OutboxChannels.Preferences,
                    "u1",
                    UpdateUserPreferencesRequest(
                        defaultPlaybackSpeed = 1.5f,
                        bedtime = BedtimePreferencesDto(enabled = true),
                    ),
                )

                val _ = queue.drain()

                sentOn(OutboxChannels.Preferences) shouldContainExactly
                    [UpdateUserPreferencesRequest(defaultPlaybackSpeed = 1.5f)]
                owedRereads() shouldContainExactly ["preferences"]
            }
        }

        test("after a dropped Bedtime, this device shows what the server has again") {
            edits(abilities = null) {
                val service = OldPreferencesService()
                val auth = FakeAuthSession(userId = "u1")
                val repo =
                    UserPreferencesRepositoryImpl(
                        channel = RpcChannel.forTest<UserPreferencesService>(service),
                        dao = db.userPreferencesDao(),
                        authSession = auth,
                        offlineEditor = OfflineEditor(queue, RoomTransactionRunner(db), auth),
                        serverSupport = FakeServerSupport(),
                    )
                repo.setBedtime(BedtimeSettings.DEFAULT.copy(enabled = true)) shouldBe AppResult.Success(Unit)
                db.userPreferencesDao().get("u1")?.bedtimeEnabled shouldBe true

                server.answer(OLD)
                val _ = queue.drain()
                DrainReconciler(
                    queue = queue,
                    registry = ClientSyncDomainRegistry(),
                    catchUp = mock(),
                    catchUpMutex = Mutex(),
                    refreshedRouter = RefreshedDomainRouter([preferencesDomain { val _ = repo.getPreferences() }]),
                ).healOwed()

                db.userPreferencesDao().get("u1")?.bedtimeEnabled shouldBe false
                service.updates.shouldBeEmpty()
            }
        }

        test("a server that supports it gets the edit whole") {
            val patch = UpdateUserPreferencesRequest(bedtime = BedtimePreferencesDto(enabled = true))
            edits(serverRunning("0.9.21")) {
                waiting(OutboxChannels.Preferences, "u1", patch)

                val _ = queue.drain()

                sentOn(OutboxChannels.Preferences) shouldContainExactly [patch]
                owedRereads().shouldBeEmpty()
            }
        }

        test("until the server has answered, an edit it may be too old for waits with those behind it, and others go") {
            edits(OLD) {
                server.hasAnswered = false
                val bedtime = UpdateUserPreferencesRequest(bedtime = BedtimePreferencesDto(enabled = true))
                val speed = UpdateUserPreferencesRequest(defaultPlaybackSpeed = 1.5f)
                val website = ContributorMutation.Update(ContributorUpdate(website = "https://x.example"))
                waiting(OutboxChannels.Preferences, "u1", bedtime)
                waiting(OutboxChannels.Preferences, "u1", speed)
                waiting(OutboxChannels.Contributors, "c1", website)
                waiting(OutboxChannels.Contributors, "c2", ContributorMutation.Update(ContributorUpdate(imageFrame = FRAME)))

                val outcome = queue.drain()

                sent.map { it.entityId } shouldContainExactly ["c1"]
                outcome.heldBack shouldBe 3
                outcome.remainingDispatchable shouldBe 3

                server.answer(serverRunning("0.9.21"))
                val _ = queue.drain()
                val _ = queue.drain()
                sentOn(OutboxChannels.Preferences) shouldContainExactly [bedtime, speed]
            }
        }

        test("chapters go without their part and book titles, and the book is read again") {
            edits(OLD) {
                val plain = ChapterInput(id = "c1", title = "One", startTime = 0, duration = 10)
                waiting(
                    OutboxChannels.Books,
                    "b1",
                    BookMutation.SetChapters([plain.copy(partTitle = "Part I", bookTitle = "Book I")]),
                )

                val _ = queue.drain()

                sentOn(OutboxChannels.Books) shouldContainExactly [BookMutation.SetChapters([plain])]
                owedRereads() shouldContainExactly ["books"]
            }
        }

        test("a book's other changes go without \"Narrated by AI\", and the book is read again") {
            edits(OLD) {
                waiting(OutboxChannels.Books, "b1", BookMutation.Update(BookUpdate(title = "Dracula", narratedByAi = true)))
                waiting(OutboxChannels.Books, "b2", BookMutation.Update(BookUpdate(narratedByAi = true)))

                val _ = queue.drain()

                sentOn(OutboxChannels.Books) shouldContainExactly [BookMutation.Update(BookUpdate(title = "Dracula"))]
                stillWaiting().shouldBeEmpty()
                owedRereads() shouldContainExactly ["books", "books"]
            }
        }

        test("a contributor's frame is left out and no longer shown, and the rest of the edit is sent") {
            edits(OLD) {
                db.contributorDao().upsert(contributor(FRAME))
                waiting(
                    OutboxChannels.Contributors,
                    "c1",
                    ContributorMutation.Update(ContributorUpdate(website = "https://x.example", imageFrame = FRAME)),
                )
                waiting(
                    OutboxChannels.Contributors,
                    "c2",
                    ContributorMutation.Update(ContributorUpdate(imageFrame = FRAME)),
                )

                val _ = queue.drain()

                sentOn(OutboxChannels.Contributors) shouldContainExactly
                    [ContributorMutation.Update(ContributorUpdate(website = "https://x.example"))]
                stillWaiting().shouldBeEmpty()
                db
                    .contributorDao()
                    .getById("c1")
                    .shouldNotBeNull()
                    .imageFrame shouldBe null
            }
        }

        test("an avatar's frame is dropped and no longer shown") {
            edits(OLD) {
                db.publicProfileDao().upsert(profile(FRAME))
                waiting(OutboxChannels.Profile, "u1", UpdateProfileRequest(avatarFrame = FRAME))

                val _ = queue.drain()

                sent.shouldBeEmpty()
                stillWaiting().shouldBeEmpty()
                db
                    .publicProfileDao()
                    .findById("u1")
                    .shouldNotBeNull()
                    .avatarFrame shouldBe null
            }
        }

        test("a finish keeps the book finished without the picked days, dated by when it was marked") {
            edits(OLD) {
                db.playbackPositionDao().save(finished(startedAt = 10 * DAY, finishedAt = 12 * DAY))
                waiting(OutboxChannels.Positions, "b1", finish(startedAt = 10 * DAY, finishedAt = 12 * DAY), OpKind.Upsert)

                val _ = queue.drain()

                sentOn(OutboxChannels.Positions) shouldContainExactly [finish(startedAt = null, finishedAt = null)]
                val shown = db.playbackPositionDao().get(BookId("b1")).shouldNotBeNull()
                shown.isFinished shouldBe true
                shown.finishedAt shouldBe MARKED_AT
                shown.startedAt shouldBe null
            }
        }

        test("a server that keeps the finish day gets it, without the start day") {
            edits(serverRunning("0.9.4")) {
                db.playbackPositionDao().save(finished(startedAt = 10 * DAY, finishedAt = 12 * DAY))
                waiting(OutboxChannels.Positions, "b1", finish(startedAt = 10 * DAY, finishedAt = 12 * DAY), OpKind.Upsert)

                val _ = queue.drain()

                sentOn(OutboxChannels.Positions) shouldContainExactly [finish(startedAt = null, finishedAt = 12 * DAY)]
                db
                    .playbackPositionDao()
                    .get(BookId("b1"))
                    .shouldNotBeNull()
                    .finishedAt shouldBe 12 * DAY
            }
        }

        test("a book played to its end keeps the moment it was finished on this device") {
            edits(OLD) {
                val playedToTheEnd = 12 * DAY + 1_234
                db.playbackPositionDao().save(finished(startedAt = 10 * DAY + 77, finishedAt = playedToTheEnd))
                waiting(OutboxChannels.Positions, "b1", finish(startedAt = null, finishedAt = playedToTheEnd), OpKind.Upsert)

                val _ = queue.drain()

                val shown = db.playbackPositionDao().get(BookId("b1")).shouldNotBeNull()
                shown.finishedAt shouldBe playedToTheEnd
                shown.startedAt shouldBe 10 * DAY + 77
            }
        }

        test("a place goes without what it says about parts to a server that doesn't know them, once it has answered") {
            val place = finish(startedAt = null, finishedAt = null).copy(finished = false)
            val withParts =
                place.copy(
                    readingOrderEntryId = "story",
                    listeningCountsFrom = 1,
                    partsQuestionAt = 2,
                    finishRecordedAt = 3,
                )
            edits(serverRunning("0.9.21")) {
                server.hasAnswered = false
                waiting(OutboxChannels.Positions, "b1", withParts, OpKind.Upsert)
                queue.drain().sent shouldBe 0

                server.hasAnswered = true
                val _ = queue.drain()

                sentOn(OutboxChannels.Positions) shouldContainExactly [place]
            }
        }

        test("an edit made for a newer server than the one that comes back is not sent whole, nor the other way round") {
            val patch = ContributorUpdate(website = "https://x.example", imageFrame = FRAME)
            [
                Triple(serverRunning("0.9.21"), OLD, patch.copy(imageFrame = null)),
                Triple(OLD, serverRunning("0.9.21"), patch),
                Triple(null, OLD, patch.copy(imageFrame = null)),
            ].forEach { [knownBefore, comesBack, expected] ->
                edits(knownBefore) {
                    server.hasAnswered = false
                    waiting(OutboxChannels.Contributors, "c1", ContributorMutation.Update(patch))
                    queue.drain().sent shouldBe 0

                    server.answer(comesBack)
                    queue.drain().sent shouldBe 1

                    sentOn(OutboxChannels.Contributors) shouldContainExactly [ContributorMutation.Update(expected)]
                }
            }
        }

        test("an edit that can't be read is left to the sender, which reports it") {
            edits(OLD) {
                val _ =
                    queue.enqueue(
                        channel = OutboxChannels.Preferences,
                        entityId = "u1",
                        op = OpKind.Update,
                        payload = "not json",
                        ownerUserId = "u1",
                    )

                val _ = queue.drain()

                sent.map { it.payload } shouldContainExactly ["not json"]
            }
        }

        test("chapters that waited go without a choice the server can't keep, with their titles, and the book is read again") {
            edits(serverRunning("0.9.21")) {
                val opener = ChapterInput(id = "c1", title = "One", startTime = 0, duration = 10, partTitle = "Part I")
                waiting(
                    OutboxChannels.Books,
                    "b1",
                    BookMutation.SetChapters([opener.copy(partOpening = PartOpening.SEPARATE)]),
                )

                val _ = queue.drain()

                sentOn(OutboxChannels.Books) shouldContainExactly [BookMutation.SetChapters([opener])]
                owedRereads() shouldContainExactly ["books"]
            }
        }
    })

private const val MARKED_AT = 20 * DAY + 5_000

private fun finish(
    startedAt: Long?,
    finishedAt: Long?,
) = RecordPositionRequest(
    bookId = "b1",
    positionMs = 0,
    lastPlayedAt = MARKED_AT,
    finished = true,
    playbackSpeed = 1f,
    currentChapterId = null,
    finishedAt = finishedAt,
    startedAt = startedAt,
)

private fun finished(
    startedAt: Long,
    finishedAt: Long,
) = PlaybackPositionEntity(
    bookId = BookId("b1"),
    positionMs = 0,
    playbackSpeed = 1f,
    hasCustomSpeed = false,
    updatedAt = MARKED_AT,
    syncedAt = null,
    lastPlayedAt = MARKED_AT,
    isFinished = true,
    finishedAt = finishedAt,
    startedAt = startedAt,
)

private fun contributor(frame: ImageFraming) =
    ContributorEntity(
        id = ContributorId("c1"),
        name = "Ray Porter",
        description = null,
        imagePath = "contributors/abc.jpg",
        createdAt = Timestamp(0L),
        updatedAt = Timestamp(0L),
        imageFrame = frame,
    )

private fun profile(frame: ImageFraming) =
    PublicProfileEntity(
        id = "u1",
        displayName = "Maya",
        avatarType = "image",
        totalSecondsAllTime = 0,
        totalSecondsLast7Days = 0,
        totalSecondsLast30Days = 0,
        totalSecondsLast365Days = 0,
        booksFinished = 0,
        currentStreakDays = 0,
        longestStreakDays = 0,
        avatarUpdatedAt = 1L,
        revision = 1,
        avatarFrame = frame,
    )

/** A server from before Bedtime: it has no such setting, so its answer reads as Bedtime off. */
private class OldPreferencesService : UserPreferencesService {
    val updates = mutableListOf<UpdateUserPreferencesRequest>()

    override suspend fun getMyPreferences(): AppResult<UserPreferencesDto> =
        AppResult.Success(UserPreferencesDto(1.0f, 30, 10, null, false))

    override suspend fun updateMyPreferences(request: UpdateUserPreferencesRequest): AppResult<UserPreferencesDto> {
        updates += request
        return getMyPreferences()
    }
}
