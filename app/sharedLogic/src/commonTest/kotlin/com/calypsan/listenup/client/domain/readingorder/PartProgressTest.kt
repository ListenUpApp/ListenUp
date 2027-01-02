package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.core.ReadingOrderEntryId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

private const val SECOND = 1_000L

/** Minutes 60 to 120 of a book. */
private val PART = minutes(60, 120)

/** Where a listener is with one part, from what they heard of the book and what they set by hand. */
class PartProgressTest :
    FunSpec({
        // ── Heard ───────────────────────────────────────────────────────────────

        test("nothing heard, or only other parts of the book: not started") {
            progress() shouldBe PartProgress.NotStarted
            progress(heard(0, 60, at = 1), heard(120, 180, at = 2)) shouldBe PartProgress.NotStarted
        }

        test("heard through to its end: finished when the listening ended, whether or not it was a part then") {
            progress(heard(50, 130, at = 7)) shouldBe PartProgress.Finished(atMs = 7)
        }

        test("heard in pieces and out of order: finished once its ending was heard") {
            progress(heard(90, 120, at = 1), heard(60, 90, at = 2)) shouldBe PartProgress.Finished(atMs = 1)
            progress(heard(60, 90, at = 1)) shouldBe PartProgress.InProgress(90 * MINUTE, percent = 50, remainingMs = 30 * MINUTE)
        }

        test("a jump to the last three minutes finishes it once they are heard") {
            progress(heard(117, 120, at = 1)) shouldBe PartProgress.Finished(atMs = 1)
        }

        test("a place at its end says nothing by itself: the player marks a part whose end was reached as it played") {
            progress(heard(120, 120, at = 1), place = SavedPlace(120 * MINUTE - 1, 1)) shouldBe PartProgress.NotStarted
        }

        test("half a minute of rewind from the next story neither starts nor finishes it") {
            progress(endingBefore(30 * SECOND, at = 1)) shouldBe PartProgress.NotStarted
            progress(heard(60, 90, at = 1), endingBefore(30 * SECOND, at = 2)).shouldBeInstanceOf<PartProgress.InProgress>()
        }

        test("the same half minute heard twice is still half a minute") {
            progress(endingBefore(30 * SECOND, at = 1), endingBefore(30 * SECOND, at = 2)) shouldBe PartProgress.NotStarted
        }

        test("one or two half-minute skips in the ending still finish it, three don't") {
            fun skipped(seconds: Long) = progress(heard(60, 118, at = 1), endingBefore(120 * SECOND - seconds * SECOND, at = 2))

            skipped(30) shouldBe PartProgress.Finished(atMs = 2)
            skipped(60) shouldBe PartProgress.Finished(atMs = 2)
            skipped(90).shouldBeInstanceOf<PartProgress.InProgress>()
        }

        test("a part under two minutes is finished by half of it") {
            val short = BookStretch(0, 80 * SECOND)

            fun heardFor(seconds: Long) = partProgressOf(short, BookListening([HeardSpan(BookStretch(0, seconds * SECOND), 1, 1)]))

            heardFor(40) shouldBe PartProgress.Finished(atMs = 1)
            heardFor(39) shouldBe PartProgress.InProgress(39 * SECOND, percent = 48, remainingMs = 41 * SECOND)
        }

        test("stopped three minutes before the end, for a postscript: in progress with three minutes left") {
            progress(heard(60, 117, at = 1)) shouldBe PartProgress.InProgress(117 * MINUTE, percent = 95, remainingMs = 3 * MINUTE)
        }

        test("overlapping parts are each worked out for themselves") {
            val listening = BookListening([heard(60, 100, at = 1)])

            partProgressOf(minutes(60, 100), listening) shouldBe PartProgress.Finished(atMs = 1)
            partProgressOf(minutes(80, 120), listening) shouldBe
                PartProgress.InProgress(100 * MINUTE, percent = 50, remainingMs = 20 * MINUTE)
        }

        test("of two times its ending was heard, the one that ended first finished it") {
            progress(heard(60, 120, at = 1, until = 9), heard(118, 120, at = 2, until = 3)) shouldBe PartProgress.Finished(atMs = 3)
        }

        test("a part that ends before it starts has no time left, not less than none") {
            partProgressOf(minutes(100, 60), BookListening(), isPlaying = true) shouldBe
                PartProgress.InProgress(100 * MINUTE, percent = 1, remainingMs = 0)
        }

        test("without the listening that finished it, it isn't finished") {
            val [first, last] = [heard(60, 90, at = 1), heard(90, 120, at = 2)]

            progress(first, last) shouldBe PartProgress.Finished(atMs = 2)
            progress(first).shouldBeInstanceOf<PartProgress.InProgress>()
        }

        test("a place at the end of the part itself says nothing either, and one short of it says that it is started") {
            val entry = ReadingOrderEntryId("part")

            fun leftAt(positionMs: Long) = partProgressOf(PART, BookListening(place = SavedPlace(positionMs, 1, entry)), entryId = entry)

            leftAt(120 * MINUTE - 1) shouldBe PartProgress.NotStarted
            leftAt(90 * MINUTE).shouldBeInstanceOf<PartProgress.InProgress>()
        }

        // ── Where to go on ──────────────────────────────────────────────────────

        test("it goes on from the last place inside it: the latest heard, or the one saved since") {
            fun listening(place: SavedPlace?) = inProgress(heard(60, 100, at = 1), heard(60, 70, at = 2), place = place).positionMs

            listening(place = null) shouldBe 70 * MINUTE
            listening(SavedPlace(75 * MINUTE, 3)) shouldBe 75 * MINUTE
            listening(SavedPlace(130 * MINUTE, 3)) shouldBe 70 * MINUTE
            listening(SavedPlace(50 * MINUTE, 3)) shouldBe 70 * MINUTE
            listening(SavedPlace(60 * MINUTE, 3)) shouldBe 60 * MINUTE
        }

        test("its end is no place to go on from, even when it was played past") {
            inProgress(heard(60, 80, at = 1), endingBefore(45 * SECOND, at = 2)).positionMs shouldBe 80 * MINUTE
            inProgress(endingBefore(45 * SECOND, at = 1)) shouldBe
                PartProgress.InProgress(60 * MINUTE, percent = 1, remainingMs = 60 * MINUTE)
        }

        test("the last second counts as its end, because the player stops a moment early") {
            inProgress(place = SavedPlace(120 * MINUTE - SECOND, 1), isPlaying = true).positionMs shouldBe 60 * MINUTE
            inProgress(place = SavedPlace(120 * MINUTE - SECOND - 1, 1), isPlaying = true) shouldBe
                PartProgress.InProgress(120 * MINUTE - SECOND - 1, percent = 99, remainingMs = SECOND + 1)
        }

        test("while it plays it is in progress from the first second, and stays finished when heard again") {
            progress(isPlaying = true) shouldBe PartProgress.InProgress(60 * MINUTE, percent = 1, remainingMs = 60 * MINUTE)
            progress(heard(60, 120, at = 1), heard(60, 70, at = 2), isPlaying = true) shouldBe PartProgress.Finished(atMs = 1)
        }

        test("a place saved in it says it is started, before any listening is on record") {
            fun left(
                atMs: Long,
                entry: String? = "this",
                discardedAt: Long? = null,
                mark: PartMark = PartMark(),
            ) = partProgressOf(
                part = PART,
                book = BookListening(place = SavedPlace(atMs, 5, entry?.let(::ReadingOrderEntryId)), countsFromMs = discardedAt),
                mark = mark,
                entryId = ReadingOrderEntryId("this"),
            )

            left(90 * MINUTE) shouldBe PartProgress.InProgress(90 * MINUTE, percent = 50, remainingMs = 30 * MINUTE)
            left(60 * MINUTE + 30 * SECOND) shouldBe PartProgress.NotStarted
            left(90 * MINUTE, entry = null) shouldBe PartProgress.NotStarted
            left(90 * MINUTE, entry = "another") shouldBe PartProgress.NotStarted
            left(130 * MINUTE) shouldBe PartProgress.NotStarted
            left(90 * MINUTE, discardedAt = 6) shouldBe PartProgress.NotStarted
            left(90 * MINUTE, mark = PartMark(countsFromMs = 6)) shouldBe PartProgress.NotStarted
            left(90 * MINUTE, mark = PartMark(finishedAtMs = 6)) shouldBe PartProgress.Finished(atMs = 6)
        }

        // ── The whole book ──────────────────────────────────────────────────────

        test("a finished book finishes its parts, unless they were finished before") {
            progress(bookFinishedAt = 9) shouldBe PartProgress.Finished(atMs = 9)
            progress(heard(60, 120, at = 1), bookFinishedAt = 9) shouldBe PartProgress.Finished(atMs = 1)
        }

        test("a book started again leaves only the parts that were heard finished") {
            progress(heard(0, 60, at = 1), bookFinishedAt = null) shouldBe PartProgress.NotStarted
            progress(heard(0, 120, at = 1), bookFinishedAt = null) shouldBe PartProgress.Finished(atMs = 1)
        }

        test("discarded progress takes the parts with it, those made later too; listening from then on counts") {
            progress(heard(60, 120, at = 1), place = SavedPlace(80 * MINUTE, 1), discardedAt = 5) shouldBe PartProgress.NotStarted
            progress(heard(60, 120, at = 1), heard(60, 120, at = 6), discardedAt = 5) shouldBe PartProgress.Finished(atMs = 6)
        }

        test("listening counts from the moment it began: what was under way when progress was discarded doesn't") {
            progress(heard(60, 120, at = 4, until = 8), discardedAt = 5) shouldBe PartProgress.NotStarted
            progress(heard(60, 120, at = 5, until = 8), discardedAt = 5) shouldBe PartProgress.Finished(atMs = 8)
        }

        test("a place saved before progress was discarded is no place to go on from") {
            fun playingFrom(savedAt: Long) =
                inProgress(place = SavedPlace(80 * MINUTE, savedAt), discardedAt = 5, isPlaying = true).positionMs

            playingFrom(savedAt = 4) shouldBe 60 * MINUTE
            playingFrom(savedAt = 5) shouldBe 80 * MINUTE
        }

        test("a book finished after its progress was discarded finishes its parts, whatever date it was given") {
            progress(bookFinishedAt = 3, discardedAt = 5) shouldBe PartProgress.Finished(atMs = 3)
        }

        // ── Marked by hand ──────────────────────────────────────────────────────

        test("marked as finished without listening, and that outlives discarded progress") {
            val marked = PartMark().markedFinished(nowMs = 4)

            progress(mark = marked) shouldBe PartProgress.Finished(atMs = 4)
            progress(heard(60, 90, at = 1), mark = marked, discardedAt = 5) shouldBe PartProgress.Finished(atMs = 4)
        }

        test("marked as not finished again, it gets back the progress it had") {
            afterUnmarking(BookListening()) shouldBe PartProgress.NotStarted
            afterUnmarking(BookListening([heard(60, 90, at = 1)])) shouldBe
                PartProgress.InProgress(90 * MINUTE, percent = 50, remainingMs = 30 * MINUTE)
        }

        test("marked as not finished after it was heard, or the whole book finished: not started") {
            val place = SavedPlace(119 * MINUTE, 3)

            afterUnmarking(BookListening([heard(60, 120, at = 3)], place)) shouldBe PartProgress.NotStarted
            afterUnmarking(BookListening(place = place, finishedAtMs = 3)) shouldBe PartProgress.NotStarted
        }

        test("heard again after that, it counts again") {
            val before = BookListening([heard(60, 120, at = 3)], finishedAtMs = 3)
            val mark = PartMark().markedNotFinished(PART, before, nowMs = 5)

            partProgressOf(PART, before.copy(spans = before.spans + heard(60, 90, at = 5)), mark) shouldBe
                PartProgress.InProgress(90 * MINUTE, percent = 50, remainingMs = 30 * MINUTE)
            partProgressOf(PART, before.copy(spans = before.spans + heard(60, 120, at = 6)), mark) shouldBe
                PartProgress.Finished(atMs = 6)
        }

        test("the book's old finish stays out for as long as the mark says so, a new one clears that and counts, even dated back") {
            val mark = PartMark().markedNotFinished(PART, BookListening(finishedAtMs = 3), nowMs = 5)
            val finishedYesterday = BookListening(finishedAtMs = 2)

            mark shouldBe PartMark(countsFromMs = 5)
            partProgressOf(PART, finishedYesterday, mark) shouldBe PartProgress.NotStarted
            partProgressOf(PART, finishedYesterday, mark.copy(countsFromMs = null)) shouldBe PartProgress.Finished(atMs = 2)
        }

        // ── When it was heard ───────────────────────────────────────────────────

        test("heard over a few days: from its beginning to the last of it, and nothing of the stories beside it") {
            val book =
                BookListening(
                    [heard(0, 50, at = 1), heard(55, 90, at = 2, until = 3), heard(90, 125, at = 4, until = 5), heard(130, 140, at = 9)],
                )
            lastHeard(PART, book, PartMark()) shouldBe HeardWhen(startedAtMs = 2, endedAtMs = 5)
        }

        test("heard again: only the last time counts") {
            val book = BookListening([heard(60, 120, at = 1), heard(60, 80, at = 5), heard(80, 120, at = 7, until = 8)])
            lastHeard(PART, book, PartMark()) shouldBe HeardWhen(startedAtMs = 5, endedAtMs = 8)
        }

        test("begun in the middle: from the first that was heard; discarded or never heard: not known") {
            val book = BookListening([heard(100, 120, at = 3, until = 4), heard(80, 100, at = 2)])
            lastHeard(PART, book, PartMark()) shouldBe HeardWhen(startedAtMs = 2, endedAtMs = 4)
            lastHeard(PART, book.copy(countsFromMs = 9), PartMark()) shouldBe null
            lastHeard(PART, BookListening(), PartMark()) shouldBe null
        }

        test("partly heard and finished by hand: known until that is taken back") {
            val book = BookListening([heard(60, 80, at = 2, until = 3)])
            lastHeard(PART, book, PartMark(finishedAtMs = 4)) shouldBe HeardWhen(startedAtMs = 2, endedAtMs = 3)
            lastHeard(PART, book, PartMark()) shouldBe null
        }

        test("a finish stamped by a clock that runs ahead can be taken back, and what is heard next counts") {
            val book = BookListening(finishedAtMs = 9)
            val mark = PartMark().markedNotFinished(PART, book, nowMs = 5)

            partProgressOf(PART, book, mark) shouldBe PartProgress.NotStarted
            partProgressOf(PART, book.copy(spans = [heard(60, 120, at = 6)]), mark) shouldBe PartProgress.Finished(atMs = 6)
        }
    })

/** Minutes [start] to [end], begun at [at] and ended at [until]. */
private fun heard(
    start: Int,
    end: Int,
    at: Long,
    until: Long = at,
) = HeardSpan(minutes(start, end), startedAtMs = at, endedAtMs = until)

/** The last [lengthMs] of [PART], and on into the next story. */
private fun endingBefore(
    lengthMs: Long,
    at: Long,
) = HeardSpan(BookStretch(PART.endMs - lengthMs, PART.endMs + 10 * MINUTE), startedAtMs = at, endedAtMs = at)

private fun progress(
    vararg heard: HeardSpan,
    place: SavedPlace? = null,
    bookFinishedAt: Long? = null,
    discardedAt: Long? = null,
    mark: PartMark = PartMark(),
    isPlaying: Boolean = false,
): PartProgress = partProgressOf(PART, BookListening(heard.toList(), place, bookFinishedAt, discardedAt), mark, isPlaying)

private fun inProgress(
    vararg heard: HeardSpan,
    place: SavedPlace? = null,
    discardedAt: Long? = null,
    isPlaying: Boolean = false,
): PartProgress.InProgress =
    progress(*heard, place = place, discardedAt = discardedAt, isPlaying = isPlaying).shouldBeInstanceOf<PartProgress.InProgress>()

/** [PART] after it was marked as finished at 4 and as not finished at 5. */
private fun afterUnmarking(book: BookListening): PartProgress =
    partProgressOf(PART, book, PartMark().markedFinished(nowMs = 4).markedNotFinished(PART, book, nowMs = 5))
