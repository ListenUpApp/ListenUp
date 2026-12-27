package com.calypsan.listenup.client.domain.history

import com.calypsan.listenup.api.dto.activity.ListenSpan
import com.calypsan.listenup.api.dto.activity.Sitting
import com.calypsan.listenup.api.dto.activity.groupIntoSittings
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.client.device.displayName
import com.calypsan.listenup.client.device.otherDeviceName
import com.calypsan.listenup.client.domain.chapter.ChapterNumbers
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.playback.chapterWindowAt
import com.calypsan.listenup.domain.stats.countedOnce
import kotlin.math.abs
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** A pause or a move shorter than this is no event: it absorbs auto-rewind and the skip buttons. */
private const val WORTH_SHOWING_MS = 60_000L

/** How the server names the spans it imports from Audiobookshelf. */
private const val IMPORTED_ID_PREFIX = "abs:"

private const val NORMAL_SPEED = 1f

/** One recorded span: [listen] is who, what and when; the positions are where in the book. */
internal data class HistorySpan(
    val id: String,
    val listen: ListenSpan,
    val startPositionMs: Long,
    val endPositionMs: Long,
    val speed: Float,
    val deviceLabel: String?,
) {
    val isImported: Boolean get() = id.startsWith(IMPORTED_ID_PREFIX)
}

/** The chapters of the library's books, for saying where in one a position is. */
internal class BookPlaces(
    private val chaptersByBook: Map<String, List<Chapter>>,
) {
    private val numbersByBook = chaptersByBook.mapValues { [_, chapters] -> ChapterNumbers.of(chapters) }

    fun placeIn(
        bookId: String,
        bookMs: Long,
    ): HistoryPlace {
        val chapters = chaptersByBook[bookId].orEmpty()
        val window = chapterWindowAt(bookMs, chapters, totalDurationMs = null)
        val chapter = chapters.getOrNull(window.index).takeUnless { window.isBeforeFirstChapter }
        return HistoryPlace(
            bookId = bookId,
            chapterNumber = chapter?.let { numbersByBook[bookId]?.numberAt(window.index) },
            chapterTitle = chapter?.title,
            inChapterMs = bookMs - (chapter?.startTime ?: 0L),
            bookMs = bookMs,
        )
    }
}

/**
 * Groups [spans], one listener's, into the sittings of [groupIntoSittings], filed under the day each began in [zone].
 *
 * Imported spans are grouped apart from this app's own: their end times were worked out by the import, so the gaps
 * around them mean nothing.
 *
 * Time is counted once over the whole history, and each span's share goes to the day its sitting began, so the days
 * add up to the total even when two books overlapped across midnight.
 */
internal fun buildListeningHistory(
    spans: List<HistorySpan>,
    books: Map<String, HistoryBook.InLibrary>,
    places: BookPlaces,
    thisDevice: DeviceInfo,
    zone: TimeZone,
    today: String,
): ListeningHistory {
    val [imported, own] = spans.partition { it.isImported }
    val sittings = [own, imported].flatMap { source -> source.groupIntoSittings { it.listen } }
    val records =
        sittings
            .map { sitting -> SittingRecord(sitting.toHistorySitting(books, places, thisDevice), sitting.parts) }
            .sortedByDescending { it.sitting.startedAtMs }
    val brief = sittings.filterNot { it.isRealListen }.mapTo(mutableSetOf()) { it.parts.first().id }
    val shares = countedShares(spans)
    return ListeningHistory(
        today = today,
        timeZone = zone.id,
        days =
            records
                .groupBy { dateOf(it.sitting.startedAtMs, zone) }
                .map { [date, ofDay] ->
                    val [short, real] = ofDay.map { it.sitting }.partition { it.key in brief }
                    HistoryDay(
                        date = date,
                        listenedMs = ofDay.flatMap { it.parts }.sumOf { shares.getValue(it.id) },
                        sittings = real,
                        brief = short,
                    )
                },
        totals = totalsOf(sittings),
        places = places,
        records = records,
    )
}

/** What each of [spans] adds to a total, by its id, with time that several of them cover counted once. */
private fun countedShares(spans: List<HistorySpan>): Map<String, Long> {
    val inEndOrder = spans.sortedWith(compareBy({ it.listen.endedAtMs }, { it.listen.startedAtMs }))
    return inEndOrder
        .zip(inEndOrder.map { it.listen }.countedOnce()) { span, counted -> span.id to counted.countedMs }
        .toMap()
}

/** What one book's [spans] add up to, by the same rule as the list. */
internal fun listeningTotals(spans: List<HistorySpan>): ListeningTotals {
    val [imported, own] = spans.partition { it.isImported }
    return totalsOf([own, imported].flatMap { source -> source.groupIntoSittings { it.listen } })
}

internal fun dateOf(
    epochMs: Long,
    zone: TimeZone,
): String =
    Instant
        .fromEpochMilliseconds(epochMs)
        .toLocalDateTime(zone)
        .date
        .toString()

private fun totalsOf(sittings: List<Sitting<HistorySpan>>) =
    ListeningTotals(
        sittings = sittings.count { it.isRealListen },
        listenedMs = sittings.flatMap { it.parts }.listenedMs(),
    )

private fun List<HistorySpan>.listenedMs(): Long = map { it.listen }.countedOnce().sumOf { it.countedMs }

private fun Sitting<HistorySpan>.toHistorySitting(
    books: Map<String, HistoryBook.InLibrary>,
    places: BookPlaces,
    thisDevice: DeviceInfo,
): HistorySitting {
    val first = parts.first()
    return HistorySitting(
        key = first.id,
        book = books[bookId] ?: HistoryBook.Removed(bookId),
        startedAtMs = startedAtMs,
        endedAtMs = endedAtMs.takeUnless { first.isImported },
        listenedMs = listenedMs,
        from = places.placeIn(bookId, first.startPositionMs),
        to = places.placeIn(bookId, parts.maxBy { it.listen.endedAtMs }.endPositionMs),
        speed = mainSpeed(parts),
        devices = if (first.isImported) [] else devicesOf(parts, thisDevice),
        isImported = first.isImported,
    )
}

/** The speed most of the time was heard at, or null when that is the normal one. */
private fun mainSpeed(parts: List<HistorySpan>): Float? =
    parts
        .groupBy { it.speed }
        .run { keys.singleOrNull() ?: maxBy { [_, atSpeed] -> atSpeed.listenedMs() }.key }
        .takeUnless { it == NORMAL_SPEED }

/** Every device's name in order of first use, or none when all of it was on [thisDevice] or no device was recorded. */
private fun devicesOf(
    parts: List<HistorySpan>,
    thisDevice: DeviceInfo,
): List<String> {
    val labels = parts.mapNotNull { it.deviceLabel }.distinct()
    val others = labels.associateWith { otherDeviceName(it, thisDevice) }
    if (others.values.all { it == null }) return []
    return labels.mapNotNull { others[it] ?: thisDevice.displayName() }.distinct()
}

/**
 * The places in a sitting worth going back to. Between two spans, a gap of [WORTH_SHOWING_MS] is a pause and a move of
 * as much is a skip; both can happen at once. Two devices playing at the same time is neither. An import knows only
 * when each of its spans began, so it has no pauses and no time for its end.
 */
internal fun timelineOf(
    record: SittingRecord,
    places: BookPlaces,
): List<TimelinePoint> {
    val parts = record.parts
    val bookId = record.sitting.book.bookId
    val imported = record.sitting.isImported

    fun place(bookMs: Long) = places.placeIn(bookId, bookMs)

    val first = parts.first()
    var last = first
    val points =
        mutableListOf<TimelinePoint>(TimelinePoint.Started(place(first.startPositionMs), first.listen.startedAtMs))
    for (next in parts.drop(1)) {
        val gapMs = next.listen.startedAtMs - last.listen.endedAtMs
        if (gapMs >= WORTH_SHOWING_MS && !imported) {
            points += TimelinePoint.Paused(place(last.endPositionMs), last.listen.endedAtMs, lengthMs = gapMs)
        }
        if (gapMs >= 0 && abs(next.startPositionMs - last.endPositionMs) >= WORTH_SHOWING_MS) {
            points +=
                TimelinePoint.Skipped(
                    place = place(next.startPositionMs),
                    atMs = next.listen.startedAtMs,
                    from = place(last.endPositionMs),
                )
        }
        if (next.listen.endedAtMs >= last.listen.endedAtMs) last = next
    }
    points += TimelinePoint.Stopped(place(last.endPositionMs), last.listen.endedAtMs.takeUnless { imported })
    return points
}
