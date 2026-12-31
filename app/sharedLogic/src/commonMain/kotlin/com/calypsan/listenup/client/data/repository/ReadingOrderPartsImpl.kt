package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.ReadingOrderPartMutation
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.connection.refusalOf
import com.calypsan.listenup.client.data.local.db.BookDao
import com.calypsan.listenup.client.data.local.db.ChapterDao
import com.calypsan.listenup.client.data.local.db.HeardSpanRow
import com.calypsan.listenup.client.data.local.db.ListeningEventDao
import com.calypsan.listenup.client.data.local.db.PlaybackPositionDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkEntity
import com.calypsan.listenup.client.data.local.db.ReadingProgressRow
import com.calypsan.listenup.client.data.sync.OfflineEditor
import com.calypsan.listenup.client.data.sync.OutboxBatch
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.readingorder.BookListening
import com.calypsan.listenup.client.domain.readingorder.BookReadingState
import com.calypsan.listenup.client.domain.readingorder.BookStretch
import com.calypsan.listenup.client.domain.readingorder.HeardSpan
import com.calypsan.listenup.client.domain.readingorder.PartMark
import com.calypsan.listenup.client.domain.readingorder.PartProgress
import com.calypsan.listenup.client.domain.readingorder.bookReadingStateOf
import com.calypsan.listenup.client.domain.readingorder.markedFinished
import com.calypsan.listenup.client.domain.readingorder.markedNotFinished
import com.calypsan.listenup.client.domain.readingorder.partProgressOf
import com.calypsan.listenup.client.domain.readingorder.savedPlaceOf
import com.calypsan.listenup.client.domain.repository.ReadingOrderParts
import com.calypsan.listenup.client.domain.repository.ServerSupport
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.IODispatcher
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.currentEpochMilliseconds
import com.calypsan.listenup.domain.readingorder.ReadingOrderPartName
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * [ReadingOrderParts] over Room and the outbox.
 *
 * @property splitOpenSpan ends the listening span the player has open for a book and begins the next one there.
 */
internal class ReadingOrderPartsImpl(
    private val edits: ReadingOrderEdits,
    private val partDao: ReadingOrderPartDao,
    private val markDao: ReadingOrderPartMarkDao,
    private val chapterDao: ChapterDao,
    private val bookDao: BookDao,
    private val playbackPositionDao: PlaybackPositionDao,
    private val listeningEventDao: ListeningEventDao,
    private val offlineEditor: OfflineEditor,
    private val serverSupport: ServerSupport,
    private val splitOpenSpan: suspend (BookId) -> Unit,
) : ReadingOrderParts {
    override fun observePartProgress(
        parts: List<ReadingOrderEntry.Part>,
    ): Flow<Map<ReadingOrderEntryId, PartProgress>> {
        if (parts.isEmpty()) return flowOf(emptyMap())
        val books = parts.map { it.bookId }.distinct()
        return combine(
            listeningEventDao.observeHeardSpans(books),
            playbackPositionDao.observeReadingProgress(books),
            markDao.observeLive(),
        ) { spans, places, marks ->
            val listening = listeningByBook(spans, places)
            val markByEntry = marks.associateBy { it.entryId }
            parts.associate { part ->
                part.id to
                    partProgressOf(
                        part = part.stretch,
                        book = listening[part.bookId] ?: BookListening(),
                        mark = markByEntry[part.id.value].toMark(),
                        entryId = part.id,
                    )
            }
        }.distinctUntilChanged()
            .flowOn(IODispatcher) // goes through every span of these books: keep it off the collector (Main).
    }

    override fun observeParts(entryIds: Set<ReadingOrderEntryId>): Flow<List<ReadingOrderEntry.Part>> {
        if (entryIds.isEmpty()) return flowOf([])
        return partDao
            .observeLive()
            .map { parts -> parts.filter { ReadingOrderEntryId(it.id) in entryIds }.map { it.toEntry() } }
            .distinctUntilChanged()
    }

    override fun observeDividableBooks(): Flow<Set<BookId>> =
        chapterDao.observeBooksWithSeveralChapters().map { it.toSet() }.distinctUntilChanged()

    override suspend fun addParts(
        id: ReadingOrderId,
        parts: List<ReadingOrderPart>,
    ): AppResult<List<ReadingOrderEntryId>> =
        editParts(id) { order ->
            val valid = parts.map { checked(it) ?: return@editParts notAPart(it) }
            edits.refusalOfHeld(parts.map { it.bookId })?.let { return@editParts it }
            val added = addAll(order.id, valid)
            if (added.isNotEmpty()) edits.markChanged(order)
            AppResult.Success(added.map { ReadingOrderEntryId(it.id) })
        }

    override suspend fun changePart(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
        part: ReadingOrderPart,
    ): AppResult<Unit> =
        editParts(id) { order ->
            val stored =
                partDao.findById(entryId.value)?.takeIf { it.readingOrderId == order.id && it.deletedAt == null }
                    ?: return@editParts noSuchPart(entryId)
            val valid = checked(part)?.takeIf { stored.bookId == part.bookId.value } ?: return@editParts notAPart(part)
            val changed = stored.changedTo(valid)
            if (changed == stored) return@editParts AppResult.Success(Unit)
            partDao.upsert(changed)
            queue(
                channel = OutboxChannels.ReadingOrderParts,
                entityId = stored.id,
                patch = ReadingOrderPartMutation.Change(stored.id, order.id, valid.part),
                coalesce = true,
            )
            edits.markChanged(order)
            AppResult.Success(Unit)
        }

    override suspend fun splitBook(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
        parts: List<ReadingOrderPart>,
        keepsBook: Boolean,
    ): AppResult<List<ReadingOrderEntryId>> =
        editParts(id) { order ->
            val current = edits.entriesOf(order.id)
            val book =
                current.firstOrNull { it.id == entryId.value && !it.isPart } ?: return@editParts noSuchPart(entryId)
            val valid =
                parts.map { part ->
                    checked(part)?.takeIf { part.bookId.value == book.bookId } ?: return@editParts notAPart(part)
                }
            if (valid.isEmpty()) return@editParts AppResult.Success([])
            edits.refusalOfHeld([BookId(book.bookId)])?.let { return@editParts it }
            val added = addAll(order.id, valid)
            if (!keepsBook) with(edits) { remove(order.id, book, replacedBy = added) }
            val at = current.indexOf(book)
            val inItsPlace = listOfNotNull(book.takeIf { keepsBook }) + added
            val _ =
                with(edits) {
                    rearrange(
                        order = order,
                        current = current.filter { keepsBook || it != book } + added,
                        requested = (current.take(at) + inItsPlace + current.drop(at + 1)).map { it.id },
                    )
                }
            edits.markChanged(order)
            AppResult.Success(added.map { ReadingOrderEntryId(it.id) })
        }

    override suspend fun restorePart(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
        after: ReadingOrderEntryId?,
    ): AppResult<Unit> =
        editParts(id) { order ->
            val part =
                partDao.findById(entryId.value)?.takeIf { it.readingOrderId == order.id }
                    ?: return@editParts noSuchPart(entryId)
            if (part.deletedAt == null) return@editParts AppResult.Success(Unit)
            edits.refusalOfHeld([BookId(part.bookId)])?.let { return@editParts it }
            val current = edits.entriesOf(order.id)
            val position = edits.nextPosition(order.id)
            partDao.upsert(part.copy(position = position, deletedAt = null))
            queue(
                channel = OutboxChannels.ReadingOrderParts,
                entityId = part.id,
                patch = ReadingOrderPartMutation.Restore(part.id, order.id),
                op = OpKind.Upsert,
            )
            with(edits) {
                moveBehind(
                    order = order,
                    current = current,
                    restored = StoredEntry(id = part.id, bookId = part.bookId, position = position, isPart = true),
                    after = after?.value,
                )
            }
            edits.markChanged(order)
            AppResult.Success(Unit)
        }

    override suspend fun markPartFinished(entryId: ReadingOrderEntryId): AppResult<PartMark> =
        changeMark(entryId) { [_, mark] -> mark.markedFinished(currentEpochMilliseconds()) }

    /** The time is taken before the open span is split, so that what is heard from here on begins after it. */
    override suspend fun markPartNotFinished(entryId: ReadingOrderEntryId): AppResult<PartMark> {
        val now = currentEpochMilliseconds()
        if (serverSupport.supports(ServerFeature.READING_ORDER_PARTS)) {
            partDao.findById(entryId.value)?.let { splitOpenSpan(BookId(it.bookId)) }
        }
        return changeMark(entryId) { [part, mark] ->
            val bookId = BookId(part.bookId)
            val listening =
                listeningByBook(
                    spans = listeningEventDao.heardSpans([bookId]),
                    places = playbackPositionDao.readingProgress([bookId]),
                )
            mark.markedNotFinished(
                part = BookStretch(part.firstStartMs, part.endMs),
                book = listening[bookId] ?: BookListening(),
                nowMs = now,
            )
        }
    }

    override suspend fun setPartMark(
        entryId: ReadingOrderEntryId,
        mark: PartMark,
    ): AppResult<Unit> =
        when (val result = changeMark(entryId) { mark }) {
            is AppResult.Success -> AppResult.Success(Unit)
            is AppResult.Failure -> result
        }

    /**
     * Makes what [change] answers all the reader says about the part [entryId], and returns what they said before. The
     * whole of it is sent each time, so a later one replaces one still queued.
     */
    private suspend fun changeMark(
        entryId: ReadingOrderEntryId,
        change: suspend (StoredPart) -> PartMark,
    ): AppResult<PartMark> {
        if (!serverSupport.supports(ServerFeature.READING_ORDER_PARTS)) {
            return serverSupport.refusalOf(ServerFeature.READING_ORDER_PARTS)
        }
        return offlineEditor.editTogether {
            val part =
                partDao.findById(entryId.value)?.takeIf { it.deletedAt == null }
                    ?: return@editTogether noSuchPart(entryId)
            val markId = "$ownerUserId:${part.id}"
            val stored = markDao.findById(markId)
            val before = stored?.takeIf { it.deletedAt == null }.toMark()
            val after = change(StoredPart(part, before))
            val now = currentEpochMilliseconds()
            val row = stored.saying(mark = after, id = markId, entryId = part.id, now = now)
            markDao.upsert(row)
            queue(
                channel = OutboxChannels.ReadingOrderPartMarks,
                entityId = markId,
                patch = row.toMutation(),
                op = OpKind.Upsert,
                coalesce = true,
            )
            AppResult.Success(before)
        }
    }

    /** [ReadingOrderEdits.editOrder], for a server that knows parts. */
    private suspend fun <R> editParts(
        id: ReadingOrderId,
        edit: suspend OutboxBatch.(ReadingOrderEntity) -> AppResult<R>,
    ): AppResult<R> {
        if (!serverSupport.supports(ServerFeature.READING_ORDER_PARTS)) {
            return serverSupport.refusalOf(ServerFeature.READING_ORDER_PARTS)
        }
        return edits.editOrder(id, edit)
    }

    private suspend fun OutboxBatch.addAll(
        orderId: String,
        parts: List<CheckedPart>,
    ): List<StoredEntry> {
        val firstPosition = edits.nextPosition(orderId)
        val now = currentEpochMilliseconds()
        return parts.mapIndexed { index, [part, endMs] ->
            with(edits) {
                addPart(orderId = orderId, part = part, endMs = endMs, position = firstPosition + index, now = now)
            }
        }
    }

    /**
     * [part] as it will be stored, with where it ends, or null when its name isn't valid or its book doesn't have both
     * chapters exactly as given, the first one first. The server asks the same.
     */
    private suspend fun checked(part: ReadingOrderPart): CheckedPart? {
        val name = ReadingOrderPartName.validate(part.name) ?: return null
        val chapters = chapterDao.getChaptersForBook(part.bookId)

        fun has(chapter: ReadingOrderPartChapter): Boolean {
            val stored = chapters.getOrNull(chapter.number - 1) ?: return false
            return stored.title == chapter.title && stored.startTime == chapter.startMs
        }
        if (!has(part.first) || !has(part.last) || part.first.number > part.last.number) return null
        val last = chapters[part.last.number - 1]
        val endMs =
            chapters.getOrNull(part.last.number)?.startTime
                ?: bookDao.totalDurationOf(part.bookId)?.takeIf { it > last.startTime }
                ?: (last.startTime + last.duration)
        return CheckedPart(part.copy(name = name), endMs).takeIf { endMs > part.first.startMs }
    }
}

/** A part that can be stored as it is, and where it ends. */
private data class CheckedPart(
    val part: ReadingOrderPart,
    val endMs: Long,
)

/** A part as it is stored, and what the reader says about it. */
private data class StoredPart(
    val part: ReadingOrderPartEntity,
    val mark: PartMark,
)

private fun ReadingOrderPartEntity.changedTo(new: CheckedPart): ReadingOrderPartEntity =
    copy(
        name = new.part.name,
        firstNumber = new.part.first.number,
        firstTitle = new.part.first.title,
        firstStartMs = new.part.first.startMs,
        lastNumber = new.part.last.number,
        lastTitle = new.part.last.title,
        lastStartMs = new.part.last.startMs,
        endMs = new.endMs,
        chaptersLost = false,
    )

internal fun ReadingOrderPartMarkEntity?.toMark(): PartMark =
    PartMark(finishedAtMs = this?.finishedAt, countsFromMs = this?.countsFrom)

private fun notAPart(part: ReadingOrderPart) =
    AppResult.Failure(
        ReadingOrderError.InvalidInput(
            debugInfo = "book=${part.bookId.value} chapters=${part.first.number}..${part.last.number}",
        ),
    )

private fun noSuchPart(entryId: ReadingOrderEntryId) =
    AppResult.Failure(ReadingOrderError.NotFound(debugInfo = "entry=${entryId.value}"))

/** What was heard of each book, and where it was left. */
internal fun listeningByBook(
    spans: List<HeardSpanRow>,
    places: List<ReadingProgressRow>,
): Map<BookId, BookListening> {
    val spansByBook = spans.groupBy { it.bookId }
    val placeByBook = places.associateBy { it.bookId }
    return (spansByBook.keys + placeByBook.keys).associateWith { bookId ->
        val place = placeByBook[bookId]
        BookListening(
            spans =
                spansByBook[bookId].orEmpty().map { span ->
                    HeardSpan(
                        stretch = BookStretch(span.startPositionMs, span.endPositionMs),
                        startedAtMs = span.startedAt,
                        endedAtMs = span.endedAt,
                    )
                },
            place = place?.run { savedPlaceOf(positionMs, lastPlayedAt, readingOrderEntryId) },
            finishedAtMs = (place?.toReadingState() as? BookReadingState.Finished)?.atMs,
            countsFromMs = place?.listeningCountsFrom,
        )
    }
}

/** The state of the whole book. */
internal fun ReadingProgressRow.toReadingState(): BookReadingState =
    bookReadingStateOf(
        positionMs = positionMs,
        durationMs = durationMs,
        isFinished = isFinished,
        finishedAtMs = finishedAt,
        lastPlayedAtMs = lastPlayedAt,
        isPlaceInPart = readingOrderEntryId != null,
    )

/** This part, of a book that is [bookDurationMs] long, or null when that isn't known. */
internal fun ReadingOrderPartEntity.toEntry(bookDurationMs: Long? = null) =
    ReadingOrderEntry.Part(
        id = ReadingOrderEntryId(id),
        bookId = BookId(bookId),
        name = name,
        first = ReadingOrderPartChapter(firstNumber, firstTitle, firstStartMs),
        last = ReadingOrderPartChapter(lastNumber, lastTitle, lastStartMs),
        endMs = endMs,
        hasLostChapters = chaptersLost,
        isOutOfReach = chaptersLost && bookDurationMs != null && firstStartMs >= bookDurationMs,
    )

/** The row [id], this one if there is any, once the reader says [mark] of the part [entryId]. */
internal fun ReadingOrderPartMarkEntity?.saying(
    mark: PartMark,
    id: String,
    entryId: String,
    now: Long,
) = ReadingOrderPartMarkEntity(
    id = id,
    entryId = entryId,
    finishedAt = mark.finishedAtMs,
    countsFrom = mark.countsFromMs,
    revision = this?.revision ?: 0,
    createdAt = this?.createdAt ?: now,
    updatedAt = now,
    deletedAt = null,
)
