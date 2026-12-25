package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.ListeningEventEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartEntity
import com.calypsan.listenup.client.data.repository.PartsOnRecordImpl
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import io.kotest.matchers.nulls.shouldNotBeNull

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
    block: suspend JumpRig.() -> Unit,
) = jumpSpec(serviceSaves = serviceSaves, autoRewinds = autoRewinds) {
    story(firstStory, startMs = STORY_STARTS, endMs = STORY_ENDS, name = "The Snow Queen")
    story(lastStory, startMs = STORY_ENDS, endMs = TALES_MS, name = "The Little Match Girl")
    block()
}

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
