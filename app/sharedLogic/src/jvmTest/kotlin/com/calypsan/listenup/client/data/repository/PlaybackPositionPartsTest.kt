package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.ReadingOrderPartMarkMutation
import com.calypsan.listenup.api.dto.ReadingOrderPartMutation
import com.calypsan.listenup.api.dto.RecordPositionRequest
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.ReadingOrderPartMarkSyncPayload
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.data.sync.SentPartMark
import com.calypsan.listenup.client.data.sync.SentPartMarks
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.data.sync.unsentPart
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.data.local.db.HeldBookFixture
import com.calypsan.listenup.client.test.db.partMarksOnSave
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.client.test.fake.serverRunning
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.currentEpochMilliseconds
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.longs.shouldBeInRange
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

private val WINTER_TALES = BookId("winter-tales")
private const val HOUR_MS = 3_600_000L
private const val STORY = "u1:story"
private const val FAR_AHEAD = 9_999_999_999_999L

/** What saving the place in a book does for the parts of that book in reading orders. */
class PlaybackPositionPartsTest :
    FunSpec({
        context("finishing the book") {
            test("says when the reader did it, and lets the listening before a \"not finished\" count again") {
                partsRig {
                    markNotFinished(at = 1_000)
                    markNotFinished(at = FAR_AHEAD, entryId = "later")
                    save(playing(at = 5))

                    val acted = timed { save(PlaybackUpdate.BookFinished(finalPositionMs = HOUR_MS)) }

                    sent().finishRecordedAt.shouldNotBeNull() shouldBeInRange acted
                    countsFrom(STORY).shouldBeNull()
                    countsFrom("u1:later") shouldBe FAR_AHEAD
                    sentMarks().shouldBeEmpty()
                }
            }

            test("on an earlier day still says when they marked it") {
                partsRig {
                    markNotFinished(at = 1_000)

                    val acted = timed { save(PlaybackUpdate.MarkComplete(startedAt = null, finishedAt = 500)) }

                    sent().finishedAt shouldBe 500
                    sent().finishRecordedAt.shouldNotBeNull() shouldBeInRange acted
                    countsFrom(STORY).shouldBeNull()
                }
            }

            test("keeps its own time when a later save replaces it before it was sent") {
                partsRig {
                    save(playing(at = 5))
                    save(PlaybackUpdate.BookFinished(finalPositionMs = HOUR_MS))
                    val finish = sent()
                    clockMovesOn()

                    save(PlaybackUpdate.Speed(positionMs = null, speed = 1.5f, custom = true))

                    sent().playbackSpeed shouldBe 1.5f
                    sent().finishRecordedAt.shouldNotBeNull() shouldBe finish.finishRecordedAt
                    sent().finishedAt shouldBe finish.finishedAt
                }
            }

            test("is forgotten when the book starts over, so the next finish has a time of its own") {
                partsRig {
                    save(playing(at = 5))
                    save(PlaybackUpdate.BookFinished(finalPositionMs = HOUR_MS))
                    clockMovesOn()

                    save(PlaybackUpdate.Restart(positionMs = 0))
                    sent().finishRecordedAt.shouldBeNull()

                    val acted = timed { save(PlaybackUpdate.BookFinished(finalPositionMs = HOUR_MS)) }
                    sent().finishRecordedAt.shouldNotBeNull() shouldBeInRange acted
                }
            }

            test("by resting in its end credits is dated by when the listener left, and only the first time") {
                partsRig {
                    markNotFinished(at = 1_000)
                    val left = PlaybackUpdate.RestingPlace(positionMs = HOUR_MS, observedAt = 2_000, finished = true)
                    row(positionMs = 5, lastPlayedAt = 1_500)

                    save(left)

                    sent().finishRecordedAt shouldBe 2_000
                    countsFrom(STORY).shouldBeNull()

                    everythingWasSent()
                    save(left.copy(observedAt = 3_000))
                    sent().finished shouldBe true
                    sent().finishRecordedAt.shouldBeNull()
                }
            }

            test("by listening into its end credits clears the mark here and tells the server") {
                partsRig {
                    markNotFinished(at = 1_000, finishedAt = 700)

                    save(playing(at = HOUR_MS / 2))
                    countsFrom(STORY) shouldBe 1_000
                    sentMarks().shouldBeEmpty()

                    save(playing(at = HOUR_MS - 1_000))

                    countsFrom(STORY).shouldBeNull()
                    sentMarks() shouldContainExactly
                        [ReadingOrderPartMarkMutation(entryId = "story", finishedAt = 700, countsFrom = null)]
                }
            }

            test("by playing on in its end credits changes no mark made since the listener got there") {
                partsRig {
                    row(positionMs = HOUR_MS - 2_000, lastPlayedAt = 900)
                    markNotFinished(at = 1_000)

                    save(playing(at = HOUR_MS - 1_000))

                    countsFrom(STORY) shouldBe 1_000
                    sentMarks().shouldBeEmpty()
                }
            }

            test("sends the mark after the part was put back, though the clock was set back in between") {
                partsRig {
                    markNotFinished(at = 1_000)
                    clockAheadMs = HOUR_MS
                    putsBack("story")
                    clockAheadMs = 0

                    save(playing(at = HOUR_MS - 1_000))
                    repeat(2) { sendEverything() }

                    sentTo.filter { it != OutboxChannels.Positions.name } shouldContainExactly
                        [OutboxChannels.ReadingOrderParts.name, OutboxChannels.ReadingOrderPartMarks.name]
                }
            }

            test("again by playing on in one that stands finished changes no mark") {
                partsRig {
                    markNotFinished(at = 1_000)
                    row(positionMs = HOUR_MS, lastPlayedAt = 900, finishedAt = 900)

                    save(playing(at = HOUR_MS - 1_000))

                    countsFrom(STORY) shouldBe 1_000
                    sentMarks().shouldBeEmpty()
                }
            }
        }

        context("getting to the end of a part") {
            val atItsEnd =
                PlaybackUpdate.PeriodicUpdate(
                    positionMs = 999,
                    speed = 1f,
                    readingOrderEntryId = "story",
                    reachesPartEnd = true,
                )

            test("stores the finish with the place, in one save, and sends both") {
                partsRig {
                    markNotFinished(at = 1_000)

                    val acted = timed { save(atItsEnd) }

                    place()?.positionMs shouldBe 999
                    val [mark] = sentMarks()
                    mark.finishedAt.shouldNotBeNull() shouldBeInRange acted
                    mark.countsFrom shouldBe 1_000
                }
            }

            test("where the book rested already is not getting there again") {
                partsRig {
                    markNotFinished(at = 1_000)
                    row(positionMs = 999, lastPlayedAt = 900, entryId = "story")

                    save(atItsEnd)

                    sentMarks().shouldBeEmpty()
                }
            }

            test("is not said of a part that has been taken out of its order") {
                partsRig {
                    save(atItsEnd)

                    sentMarks().shouldBeEmpty()
                }
            }

            test("is not kept for a server that knows no parts") {
                partsRig(FakeServerSupport(abilities = serverRunning("0.9.21"))) {
                    markNotFinished(at = 1_000)

                    save(atItsEnd)

                    db
                        .readingOrderPartMarkDao()
                        .findById(STORY)
                        ?.finishedAt
                        .shouldBeNull()
                }
            }
        }

        context("undoing the start of a part whose end was reached") {
            val atItsEnd =
                PlaybackUpdate.PeriodicUpdate(
                    positionMs = 999,
                    speed = 1f,
                    readingOrderEntryId = "story",
                    reachesPartEnd = true,
                )

            suspend fun PartsRig.mark() = db.readingOrderPartMarkDao().findById(STORY).shouldNotBeNull()

            /** What sync brings for the part. */
            suspend fun PartsRig.arrives(
                finishedAt: Long?,
                revision: Long,
            ) = db.readingOrderPartMarkDao().upsert(
                mark().copy(finishedAt = finishedAt, revision = revision, updatedAt = finishedAt ?: 0),
            )

            test("takes the finish back, and is as old as what was said before") {
                partsRig {
                    markNotFinished(at = 1_000)
                    save(atItsEnd)

                    save(PlaybackUpdate.PutBack(place = null, jumpedAtMs = 0))

                    mark().finishedAt.shouldBeNull()
                    mark().updatedAt shouldBe 1
                    sentMarks().last().finishedAt.shouldBeNull()
                    countsFrom(STORY) shouldBe 1_000
                }
            }

            test("leaves the finish that another device's replaced it with, though that is earlier") {
                partsRig {
                    markNotFinished(at = 1_000)
                    save(atItsEnd)
                    arrives(finishedAt = 5_000, revision = 9)

                    save(PlaybackUpdate.PutBack(place = null, jumpedAtMs = 0))

                    mark().finishedAt shouldBe 5_000
                }
            }

            test("takes back the server's copy of the finish, but not what the reader or another device said after it") {
                partsRig {
                    markNotFinished(at = 1_000)
                    save(atItsEnd)
                    val finish = mark()
                    val copy =
                        ReadingOrderPartMarkSyncPayload(
                            id = STORY,
                            entryId = "story",
                            finishedAt = finish.finishedAt.shouldNotBeNull() - 200,
                            countsFrom = 1_000,
                            revision = 9,
                            updatedAt = 1,
                            createdAt = 1,
                        )
                    marksSent.note(STORY, SentPartMark(finish.toMutation(), saidAt = finish.updatedAt, stored = copy))

                    val byHand = copy.finishedAt.shouldNotBeNull() + 7
                    arrives(finishedAt = byHand, revision = 9)
                    save(PlaybackUpdate.PutBack(place = null, jumpedAtMs = 0))
                    mark().finishedAt shouldBe byHand

                    arrives(finishedAt = copy.finishedAt, revision = 10)
                    save(PlaybackUpdate.PutBack(place = null, jumpedAtMs = 0))
                    mark().finishedAt shouldBe copy.finishedAt

                    arrives(finishedAt = copy.finishedAt, revision = 9)
                    save(PlaybackUpdate.PutBack(place = null, jumpedAtMs = 0))
                    mark().finishedAt.shouldBeNull()
                }
            }
        }

        context("undoing a jump out of a finished book") {
            test("says nothing new about its parts, and puts back the part the place was in") {
                partsRig {
                    markNotFinished(at = 1_000)
                    row(positionMs = HOUR_MS, lastPlayedAt = 900, finishedAt = 900, entryId = "story")
                    val before = place()
                    save(PlaybackUpdate.Restart(positionMs = 5))
                    place()?.readingOrderEntryId.shouldBeNull()

                    save(PlaybackUpdate.PutBack(before))

                    countsFrom(STORY) shouldBe 1_000
                    sent().undoesRelisten shouldBe true
                    sent().finishRecordedAt.shouldBeNull()
                    sent().readingOrderEntryId shouldBe "story"
                    place()?.readingOrderEntryId shouldBe "story"
                }
            }

            test("doesn't hide a real finish made before the undo was sent") {
                partsRig {
                    markNotFinished(at = 1_000)
                    row(positionMs = HOUR_MS, lastPlayedAt = 900, finishedAt = 900)
                    val before = place()
                    save(PlaybackUpdate.Restart(positionMs = 5))
                    save(PlaybackUpdate.PutBack(before))

                    val acted = timed { save(PlaybackUpdate.MarkComplete(startedAt = null, finishedAt = null)) }

                    sent().finishRecordedAt.shouldNotBeNull() shouldBeInRange acted
                    countsFrom(STORY).shouldBeNull()
                }
            }
        }

        context("discarding the progress of the book") {
            test("makes only listening from now on count for its parts, and leaves what was marked by hand") {
                partsRig {
                    markNotFinished(at = 1_000, finishedAt = 700)
                    row(positionMs = 5, lastPlayedAt = 900, entryId = "story")

                    val acted = timed { save(PlaybackUpdate.DiscardProgress) }

                    sent().listeningCountsFrom.shouldNotBeNull() shouldBeInRange acted
                    sent().readingOrderEntryId.shouldBeNull()
                    countsFrom(STORY) shouldBe 1_000
                }
            }

            test("is said again with every later place, so a coalesced save can't lose it") {
                partsRig {
                    row(positionMs = 5, lastPlayedAt = 900)
                    save(PlaybackUpdate.DiscardProgress)
                    val discarded = sent().listeningCountsFrom.shouldNotBeNull()

                    save(playing(at = 40))

                    sent().positionMs shouldBe 40
                    sent().listeningCountsFrom shouldBe discarded
                }
            }
        }

        test("listening to the book itself takes the place out of the part, and a new speed doesn't") {
            partsRig {
                row(positionMs = 5, lastPlayedAt = 900, entryId = "story")

                save(PlaybackUpdate.Speed(positionMs = null, speed = 1.5f, custom = true))
                sent().readingOrderEntryId shouldBe "story"

                save(playing(at = 40))
                sent().readingOrderEntryId.shouldBeNull()
                place()?.readingOrderEntryId.shouldBeNull()
            }
        }

        context("playing a part") {
            test("says which one from the first moment on, also of a book never played") {
                partsRig {
                    save(PlaybackUpdate.PlaybackStarted(positionMs = 5, speed = 1f, readingOrderEntryId = "story"))
                    place()?.readingOrderEntryId shouldBe "story"
                    sent().readingOrderEntryId shouldBe "story"

                    save(playing(at = 40).copy(readingOrderEntryId = "later"))
                    place()?.readingOrderEntryId shouldBe "later"
                    sent().readingOrderEntryId shouldBe "later"
                }
            }

            test("of a finished book leaves it finished, here and in what is sent") {
                partsRig {
                    row(positionMs = HOUR_MS, lastPlayedAt = 900, finishedAt = 900)

                    save(PlaybackUpdate.PlaybackStarted(positionMs = 5, speed = 1f, readingOrderEntryId = "story"))
                    save(playing(at = 40).copy(readingOrderEntryId = "story"))

                    place()?.isFinished shouldBe true
                    place()?.finishedAtMs shouldBe 900
                    sent().finished shouldBe true
                    sent().finishRecordedAt.shouldBeNull()
                }
            }

            test("rests in it, unless newer listening knows better") {
                partsRig {
                    val left =
                        PlaybackUpdate.RestingPlace(
                            positionMs = 40,
                            observedAt = 2_000,
                            finished = false,
                            readingOrderEntryId = "story",
                        )
                    save(left)
                    place()?.readingOrderEntryId shouldBe "story"

                    row(positionMs = 5, lastPlayedAt = 1_500)
                    save(left)
                    place()?.readingOrderEntryId shouldBe "story"
                    sent().readingOrderEntryId shouldBe "story"

                    row(positionMs = 5, lastPlayedAt = 3_000, entryId = "later")
                    save(left)
                    place()?.readingOrderEntryId shouldBe "later"
                }
            }
        }

        test("settling whether the parts finished the book moves nothing else, and only ever forward") {
            partsRig {
                row(positionMs = 5, lastPlayedAt = 900, entryId = "story")

                save(PlaybackUpdate.SettlePartsQuestion(atMs = 2_000))
                save(PlaybackUpdate.SettlePartsQuestion(atMs = 1_000))

                place()?.partsQuestionAtMs shouldBe 2_000
                place()?.lastPlayedAtMs shouldBe 900
                place()?.readingOrderEntryId shouldBe "story"
                sent().partsQuestionAt shouldBe 2_000
                sent().lastPlayedAt shouldBe 900
                sent().positionMs shouldBe 5
            }
        }

        test("marking the whole book as finished takes the place out of the part it was in") {
            partsRig {
                row(positionMs = 5, lastPlayedAt = 900, entryId = "story")

                save(PlaybackUpdate.MarkComplete(startedAt = null, finishedAt = null))

                sent().readingOrderEntryId.shouldBeNull()
                place()?.readingOrderEntryId.shouldBeNull()
            }
        }

        [serverRunning("0.9.21"), null].forEach { abilities ->
            test("a server ${abilities?.let { "too old for parts" } ?: "never reached"} is told nothing about them") {
                partsRig(FakeServerSupport(abilities)) {
                    row(positionMs = 5, lastPlayedAt = 900, entryId = "story")
                    save(PlaybackUpdate.DiscardProgress)
                    sent().listeningCountsFrom.shouldBeNull()

                    save(PlaybackUpdate.BookFinished(finalPositionMs = HOUR_MS))

                    sent().finished shouldBe true
                    sent().finishRecordedAt.shouldBeNull()
                }
            }
        }
    })

private fun playing(at: Long) = PlaybackUpdate.PeriodicUpdate(positionMs = at, speed = 1f)

/** Runs [act] and returns the stretch of time it took. */
private suspend fun timed(act: suspend () -> Unit): LongRange {
    val start = currentEpochMilliseconds()
    act()
    return start..currentEpochMilliseconds()
}

private suspend fun clockMovesOn() = withContext(Dispatchers.Default) { delay(5) }

private class PartsRig(
    server: FakeServerSupport,
) {
    val db = createInMemoryTestDatabase()
    val marksSent = SentPartMarks()
    private val outbox = db.pendingOperationV2Dao()

    /** How far ahead of the real time the device's clock stamps what is queued. */
    var clockAheadMs = 0L

    /** The channel of each op the server got, in order. */
    val sentTo = mutableListOf<String>()
    private val queue =
        PendingOperationQueue(
            dao = outbox,
            sender = { op ->
                sentTo += op.domainName
                AppResult.Success(Unit)
            },
            nowMillis = { currentEpochMilliseconds() + clockAheadMs },
        )
    private val positions =
        PlaybackPositionRepositoryImpl(
            dao = db.playbackPositionDao(),
            partMarks = partMarksOnSave(db, marksSent),
            transactionRunner = RoomTransactionRunner(db),
            pendingQueue = queue,
            authSession = FakeAuthSession(userId = "u1"),
            serverSupport = server,
            deviceInfo = { DeviceInfo(deviceName = "Test phone") },
        )

    suspend fun save(update: PlaybackUpdate) {
        positions.savePlaybackState(WINTER_TALES, update) shouldBe AppResult.Success(Unit)
    }

    suspend fun place() = (positions.get(WINTER_TALES) as AppResult.Success).data

    suspend fun row(
        positionMs: Long,
        lastPlayedAt: Long,
        finishedAt: Long? = null,
        entryId: String? = null,
    ) = db.playbackPositionDao().save(
        PlaybackPositionEntity(
            bookId = WINTER_TALES,
            positionMs = positionMs,
            playbackSpeed = 1f,
            updatedAt = lastPlayedAt,
            lastPlayedAt = lastPlayedAt,
            isFinished = finishedAt != null,
            finishedAt = finishedAt,
            readingOrderEntryId = entryId,
        ),
    )

    /** The part [entryId] of the book, marked as not finished at [at]. */
    suspend fun markNotFinished(
        at: Long,
        entryId: String = "story",
        finishedAt: Long? = null,
    ) {
        db.readingOrderPartDao().upsert(unsentPart(entryId, "order", revision = 1).copy(bookId = WINTER_TALES.value))
        db.readingOrderPartMarkDao().upsert(
            ReadingOrderPartMarkEntity(
                id = "u1:$entryId",
                entryId = entryId,
                finishedAt = finishedAt,
                countsFrom = at,
                revision = 3,
                createdAt = 1,
                updatedAt = 1,
                deletedAt = null,
            ),
        )
    }

    suspend fun countsFrom(markId: String): Long? =
        db
            .readingOrderPartMarkDao()
            .findById(markId)
            .shouldNotBeNull()
            .countsFrom

    suspend fun everythingWasSent() = outbox.deleteAll()

    suspend fun sendEverything() {
        val _ = queue.drain()
    }

    /** The reader puts the part [entryId] back in its order. */
    suspend fun putsBack(entryId: String) =
        queue.enqueue(
            channel = OutboxChannels.ReadingOrderParts,
            entityId = entryId,
            op = OpKind.Upsert,
            payload =
                contractJson.encodeToString(
                    ReadingOrderPartMutation.serializer(),
                    ReadingOrderPartMutation.Restore(entryId, "order"),
                ),
            ownerUserId = "u1",
        )

    suspend fun sent(): RecordPositionRequest =
        outbox
            .queuedOpsIn(OutboxChannels.Positions.name, "u1")
            .single()
            .let { contractJson.decodeFromString(RecordPositionRequest.serializer(), it.payload) }

    suspend fun sentMarks(): List<ReadingOrderPartMarkMutation> =
        outbox
            .queuedOpsIn(OutboxChannels.ReadingOrderPartMarks.name, "u1")
            .map { contractJson.decodeFromString(ReadingOrderPartMarkMutation.serializer(), it.payload) }
}

private fun partsRig(
    server: FakeServerSupport = FakeServerSupport(),
    block: suspend PartsRig.() -> Unit,
) = runTest {
    val rig = PartsRig(server)
    try {
        HeldBookFixture.seedBook(rig.db, WINTER_TALES.value, durationMs = HOUR_MS)
        rig.block()
    } finally {
        rig.db.close()
    }
}
