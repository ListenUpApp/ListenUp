package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.ChapterEntity
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.ListeningEventEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartEntity
import com.calypsan.listenup.client.data.repository.PartsOnRecordImpl
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ChapterId
import com.calypsan.listenup.core.ReadingOrderEntryId
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent

/** A minute, in milliseconds. */
internal const val MIN = 60_000L

/** The two hours of a [JumpRig] book: a preface and two stories, the second of which runs into the end credits. */
internal const val STORY_STARTS = MIN
internal const val STORY_ENDS = 60 * MIN
internal const val TALES_MS = 120 * MIN

internal val tales = BookId("book-b")
internal val firstStory = ReadingOrderEntryId("first")
internal val lastStory = ReadingOrderEntryId("last")

internal fun realPartsOnRecord(db: ListenUpDatabase) =
    PartsOnRecordImpl(
        partDao = db.readingOrderPartDao(),
        markDao = db.readingOrderPartMarkDao(),
        bookDao = db.bookDao(),
        playbackPositionDao = db.playbackPositionDao(),
        listeningEventDao = db.listeningEventDao(),
    )

/** [jumpSpec] with both stories of [tales] in a reading order. */
internal fun partSpec(
    serviceSaves: Boolean = false,
    autoRewinds: Boolean = false,
    keepsHistory: Boolean = false,
    block: suspend JumpRig.() -> Unit,
) = jumpSpec(serviceSaves = serviceSaves, autoRewinds = autoRewinds, keepsHistory = keepsHistory) {
    bothStories()
    block()
}

internal suspend fun JumpRig.bothStories() {
    story(firstStory, startMs = STORY_STARTS, endMs = STORY_ENDS, name = "The Snow Queen")
    story(lastStory, startMs = STORY_ENDS, endMs = TALES_MS, name = "The Little Match Girl")
}

/** The listener picks [id], and it has got to [to]. */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun JumpRig.hears(
    id: ReadingOrderEntryId,
    to: Long,
) {
    session.session.partPlay.play(onRecord(id))
    testScope.runCurrent()
    player.advancePosition(to)
    testScope.runCurrent()
}

/** [load] asks for a book that is never handed to the player: the listener calls it off, or the server can't be reached. */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun JumpRig.loadEndsEarly(
    isCalledOff: Boolean,
    load: suspend () -> Unit,
) {
    if (isCalledOff) server.hold() else server.fails = true
    load()
    testScope.runCurrent()
    if (isCalledOff) session.session.pause()
    testScope.runCurrent()
    server.release()
    server.fails = false
    testScope.runCurrent()
}

/** A headset plays [tales] and pauses it again. It reaches the player itself, which only the service hears. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun JumpRig.headsetPlays(
    from: Long,
    to: Long,
) {
    tracker.onPlaybackStarted(tales, from, speed = 1f, durationMs = TALES_MS)
    testScope.runCurrent()
    tracker.onPositionUpdate(tales, to, speed = 1f)
    tracker.onPlaybackPaused(tales, to, speed = 1f, durationMs = TALES_MS)
    testScope.runCurrent()
}

/** The whole of [tales] was heard, some time ago. */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun JumpRig.finishTales() {
    positions
        .savePlaybackState(tales, PlaybackUpdate.BookFinished(TALES_MS))
        .shouldBeInstanceOf<AppResult.Success<Unit>>()
    testScope.runCurrent()
}

/** [tales] has a chapter for its preface and one for each story. */
internal suspend fun JumpRig.chaptersOfTales() =
    db.chapterDao().upsertAll(
        [0L to STORY_STARTS, STORY_STARTS to STORY_ENDS, STORY_ENDS to TALES_MS].map { [startMs, endMs] ->
            ChapterEntity(
                id = ChapterId("from-$startMs"),
                bookId = tales,
                title = "From $startMs",
                duration = endMs - startMs,
                startTime = startMs,
            )
        },
    )

internal suspend fun JumpRig.story(
    id: ReadingOrderEntryId,
    startMs: Long,
    endMs: Long,
    name: String,
    deletedAt: Long? = null,
) = db.readingOrderPartDao().upsert(
    ReadingOrderPartEntity(
        id = id.value,
        readingOrderId = "winter",
        bookId = tales.value,
        position = 0,
        name = name,
        firstNumber = 1,
        firstTitle = name,
        firstStartMs = startMs,
        lastNumber = 1,
        lastTitle = name,
        lastStartMs = startMs,
        endMs = endMs,
        createdAt = 1,
        deletedAt = deletedAt,
    ),
)

internal suspend fun JumpRig.onRecord(id: ReadingOrderEntryId): PlayingPart =
    realPartsOnRecord(db).find(id).shouldNotBeNull()

/** [tales] was heard from [fromMs] to [toMs], long ago. */
internal suspend fun JumpRig.heardBefore(
    fromMs: Long,
    toMs: Long,
    at: Long = 1_000L,
) = db.listeningEventDao().upsert(
    ListeningEventEntity(
        id = "$fromMs-$toMs-$at",
        userId = "u1",
        bookId = tales.value,
        startPositionMs = fromMs,
        endPositionMs = toMs,
        startedAt = at,
        endedAt = at,
        playbackSpeed = 1f,
        tz = "UTC",
        deviceLabel = null,
    ),
)
