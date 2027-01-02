package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkEntity
import com.calypsan.listenup.client.data.repository.listeningByBook
import com.calypsan.listenup.client.data.repository.toMark
import com.calypsan.listenup.client.domain.readingorder.BookListening
import com.calypsan.listenup.client.domain.readingorder.BookStretch
import com.calypsan.listenup.client.domain.readingorder.PartProgress
import com.calypsan.listenup.client.domain.readingorder.partProgressOf
import com.calypsan.listenup.core.ReadingOrderEntryId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent

/** Getting to the end of a story while it plays as one finishes it, however the listener got there. */
@OptIn(ExperimentalCoroutinesApi::class)
class PartReachedToItsEndTest :
    FunSpec({
        [false, true].forEach { serviceSaves ->
            context(if (serviceSaves) "where a service saves, as on Android," else "where the manager saves,") {
                [Story(firstStory, STORY_STARTS, STORY_ENDS), Story(lastStory, STORY_ENDS, TALES_MS)].forEach { story ->
                    context("the ${story.id.value} story") {
                        test("skipped to its end is finished") {
                            reaching(serviceSaves) {
                                hears(story.id, to = story.startMs + 5 * MIN)
                                skipTo(story.endMs)

                                session.loaded.phase shouldBe PlayerPhase.Finished
                                progressOf(story.id).shouldBeInstanceOf<PartProgress.Finished>()
                            }
                        }

                        test("moved to its end while it is paused is finished") {
                            reaching(serviceSaves) {
                                hears(story.id, to = story.startMs + 5 * MIN)
                                pause()
                                skipTo(story.endMs)

                                progressOf(story.id).shouldBeInstanceOf<PartProgress.Finished>()
                            }
                        }

                        test("skipped to somewhere short of its end is not finished") {
                            reaching(serviceSaves) {
                                hears(story.id, to = story.startMs + 5 * MIN)
                                skipTo(story.endMs - 5_000)
                                pause()

                                markOf(story.id).shouldBeNull()
                            }
                        }

                        test("marked as not finished stays so until its end is reached again") {
                            reaching(serviceSaves) {
                                hears(story.id, to = story.startMs + 5 * MIN)
                                skipTo(story.endMs)
                                marked(story.id, finishedAt = null)

                                session.session.closeBook()
                                testScope.runCurrent()
                                progressOf(story.id) shouldBe PartProgress.NotStarted

                                hears(story.id, to = story.startMs + 5 * MIN)
                                pause()
                                markOf(story.id).shouldNotBeNull().finishedAt.shouldBeNull()

                                skipTo(story.endMs)
                                progressOf(story.id).shouldBeInstanceOf<PartProgress.Finished>()
                            }
                        }

                        test("keeps the day it was first finished when it is played again") {
                            reaching(serviceSaves) {
                                marked(story.id, finishedAt = 5_000)
                                hears(story.id, to = story.startMs + 5 * MIN)
                                skipTo(story.endMs)

                                progressOf(story.id) shouldBe PartProgress.Finished(atMs = 5_000)
                            }
                        }

                        test("is not finished once its start is undone, though its end was reached by accident") {
                            reaching(serviceSaves) {
                                savePlace(tales, 20 * MIN)
                                val undo = jump.playPart(onRecord(story.id))
                                settle()
                                heard(5_000)
                                skipTo(story.endMs)
                                progressOf(story.id).shouldBeInstanceOf<PartProgress.Finished>()

                                undo.undo()
                                settle()

                                markOf(story.id)?.finishedAt.shouldBeNull()
                                place(tales).positionMs shouldBe 20 * MIN
                            }
                        }

                        test("starting over from its beginning and reaching its end by accident leaves nothing once undone") {
                            reaching(serviceSaves) {
                                hears(story.id, to = story.startMs)
                                pause()
                                idle(MIN)
                                val undo = jump.startPartOver(onRecord(story.id))
                                settle()
                                heard(5_000)
                                skipTo(story.endMs)

                                undo.undo()
                                settle()

                                markOf(story.id)?.finishedAt.shouldBeNull()
                            }
                        }
                    }
                }

                test("a story finished before another one was started stays finished when that is undone") {
                    reaching(serviceSaves) {
                        hears(firstStory, to = 5 * MIN)
                        skipTo(STORY_ENDS)
                        idle(MIN)
                        val undo = jump.playPart(onRecord(lastStory))
                        settle()
                        heard(5_000)
                        skipTo(TALES_MS)

                        undo.undo()
                        settle()

                        progressOf(firstStory).shouldBeInstanceOf<PartProgress.Finished>()
                        markOf(lastStory)?.finishedAt.shouldBeNull()
                    }
                }

                test("a story marked by hand after it was started stays finished when that is undone") {
                    reaching(serviceSaves) {
                        savePlace(tales, 20 * MIN)
                        val undo = jump.playPart(onRecord(firstStory))
                        settle()
                        heard(5_000)
                        marked(firstStory, finishedAt = 7_000)

                        undo.undo()
                        settle()

                        progressOf(firstStory) shouldBe PartProgress.Finished(atMs = 7_000)
                    }
                }

                test("the book itself, played through a story or moved past it, finishes none") {
                    reaching(serviceSaves) {
                        playing(tales, STORY_ENDS - 2_000)
                        heard(4_000)
                        skipTo(10 * MIN)
                        skipTo(TALES_MS - 10 * MIN)
                        pause()

                        markOf(firstStory).shouldBeNull()
                        markOf(lastStory).shouldBeNull()
                    }
                }
            }
        }

        test("a story heard to its end needs no mark, so starting the book afresh takes its finish too") {
            partSpec(keepsHistory = true) {
                hears(firstStory, to = 50 * MIN)
                repeat(10) { heard(MIN) }

                session.loaded.phase shouldBe PlayerPhase.Finished
                progressOf(firstStory).shouldBeInstanceOf<PartProgress.Finished>()
                markOf(firstStory).shouldBeNull()
            }
        }
    })

private data class Story(
    val id: ReadingOrderEntryId,
    val startMs: Long,
    val endMs: Long,
)

private fun reaching(
    serviceSaves: Boolean,
    block: suspend JumpRig.() -> Unit,
) = partSpec(serviceSaves = serviceSaves) {
    if (serviceSaves) startService()
    block()
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun JumpRig.skipTo(positionMs: Long) {
    session.session.seekTo(positionMs)
    testScope.runCurrent()
}

private suspend fun JumpRig.markOf(id: ReadingOrderEntryId): ReadingOrderPartMarkEntity? =
    db.readingOrderPartMarkDao().liveForEntry(id.value)

/** The listener says by hand when they finished [id], or that they didn't. */
private suspend fun JumpRig.marked(
    id: ReadingOrderEntryId,
    finishedAt: Long?,
) = db.readingOrderPartMarkDao().upsert(
    ReadingOrderPartMarkEntity(
        id = "u1:${id.value}",
        entryId = id.value,
        finishedAt = finishedAt,
        countsFrom = null,
        createdAt = 1,
        updatedAt = 1,
        deletedAt = null,
    ),
)

private suspend fun JumpRig.progressOf(id: ReadingOrderEntryId): PartProgress {
    val part = db.readingOrderPartDao().findById(id.value).shouldNotBeNull()
    val listening =
        listeningByBook(
            spans = db.listeningEventDao().heardSpans([tales]),
            places = db.playbackPositionDao().readingProgress([tales]),
        )
    return partProgressOf(
        part = BookStretch(part.firstStartMs, part.endMs),
        book = listening[tales] ?: BookListening(),
        mark = markOf(id).toMark(),
        entryId = id,
    )
}
