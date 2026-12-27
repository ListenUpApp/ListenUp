package com.calypsan.listenup.client.features.listeninghistory

import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.domain.history.HistorySitting
import com.calypsan.listenup.client.domain.history.ListeningTotals
import com.calypsan.listenup.client.features.nowplaying.spokenDuration
import com.calypsan.listenup.client.playback.PlaybackPresets
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.history_book_removed
import listenup.composeapp.generated.resources.history_devices_then
import listenup.composeapp.generated.resources.history_duration_seconds
import listenup.composeapp.generated.resources.history_imported
import listenup.composeapp.generated.resources.history_on_device
import listenup.composeapp.generated.resources.history_on_device_detail
import listenup.composeapp.generated.resources.history_place
import listenup.composeapp.generated.resources.history_place_range
import listenup.composeapp.generated.resources.history_play_book_place_a11y
import listenup.composeapp.generated.resources.history_play_book_start_a11y
import listenup.composeapp.generated.resources.history_play_chapter_start_a11y
import listenup.composeapp.generated.resources.history_play_place_a11y
import listenup.composeapp.generated.resources.history_speed
import listenup.composeapp.generated.resources.history_spoken_seconds
import listenup.composeapp.generated.resources.history_spoken_seconds_one
import listenup.composeapp.generated.resources.history_time_range
import listenup.composeapp.generated.resources.history_totals
import listenup.composeapp.generated.resources.history_totals_one
import listenup.composeapp.generated.resources.player_spoken_hours_minutes
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.milliseconds
import listenup.composeapp.generated.resources.history_place_named
import listenup.composeapp.generated.resources.history_play_named_start_a11y
import listenup.composeapp.generated.resources.history_play_named_place_a11y

/** What sits between facts on one line. */
internal const val FACT_SEPARATOR = " · "

private const val SECOND_MS = 1_000L
private const val MINUTE_MS = 60_000L
private const val NO_BREAK_SPACE = '\u00A0'

/** The book's title, or what is said for one that is gone. */
@Composable
internal fun HistoryBook.displayTitle(): String =
    when (this) {
        is HistoryBook.InLibrary -> title
        is HistoryBook.Removed -> stringResource(Res.string.history_book_removed)
    }

/** "47m", "1h 4m", or "14s" for less than a minute. */
@Composable
internal fun listenedText(ms: Long): String =
    if (ms < MINUTE_MS) {
        stringResource(Res.string.history_duration_seconds, (ms / SECOND_MS).toInt())
    } else {
        DurationFormatter.hoursMinutesCompact(ms.milliseconds)
    }

/** [listenedText] as a screen reader should say it: "47 minutes", "14 seconds". */
@Composable
internal fun spokenListened(ms: Long): String =
    if (ms < MINUTE_MS) spokenSeconds((ms / SECOND_MS).toInt()) else spokenDuration(ms.milliseconds)

@Composable
private fun spokenSeconds(seconds: Int): String =
    if (seconds == 1) {
        stringResource(Res.string.history_spoken_seconds_one)
    } else {
        stringResource(Res.string.history_spoken_seconds, seconds)
    }

/** "14 sittings · 7h 55m". */
@Composable
internal fun totalsText(totals: ListeningTotals): String {
    val listened = listenedText(totals.listenedMs)
    return if (totals.sittings == 1) {
        stringResource(Res.string.history_totals_one, listened)
    } else {
        stringResource(Res.string.history_totals, totals.sittings, listened)
    }
}

/** "9:41–10:38 pm", or "7:30 pm" alone when the end was never recorded. */
@Composable
internal fun HistorySitting.timeRange(formats: HistoryFormats): String {
    val endMs = endedAtMs ?: return formats.clockTime(startedAtMs)
    val [start, end] = formats.clockTimes(startedAtMs, endMs)
    return stringResource(Res.string.history_time_range, start, end)
}

/** How it was heard, where that is worth saying: "1.5×", "on iPad", "Imported". */
@Composable
internal fun HistorySitting.circumstances(): List<String> {
    val speedWords = speedText()
    val deviceWords = if (devices.isEmpty()) null else stringResource(Res.string.history_on_device, deviceNames())
    val importedWord = if (isImported) stringResource(Res.string.history_imported) else null
    return listOfNotNull(speedWords, deviceWords, importedWord)
}

/** "1.5×", or null at 1×. */
@Composable
internal fun HistorySitting.speedText(): String? =
    speed?.let { stringResource(Res.string.history_speed, PlaybackPresets.speedNumber(it)) }

/** "On iPad", or null when it was heard on this device alone. */
@Composable
internal fun HistorySitting.deviceLine(): String? =
    if (devices.isEmpty()) null else stringResource(Res.string.history_on_device_detail, deviceNames())

/** "iPhone, then iPad". */
@Composable
private fun HistorySitting.deviceNames(): String {
    var names = devices.first()
    devices.drop(1).forEach { names = stringResource(Res.string.history_devices_then, names, it) }
    return names
}

/** "Ch 12 · 4:02", "Part Two · 4:02" for a chapter shown as its part's header, or "1:30:30" in a book without chapters. */
@Composable
internal fun placeText(place: HistoryPlace): String {
    val name = place.chapterTitle ?: return place.clock()
    return when (val number = place.chapterNumber) {
        null -> stringResource(Res.string.history_place_named, name, place.clock())
        else -> stringResource(Res.string.history_place, number, place.clock())
    }
}

/** [placeText] outside composition, for a message. */
internal suspend fun placeMessage(place: HistoryPlace): String {
    val name = place.chapterTitle ?: return place.clock()
    return when (val number = place.chapterNumber) {
        null -> getString(Res.string.history_place_named, name, place.clock())
        else -> getString(Res.string.history_place, number, place.clock())
    }
}

private fun HistoryPlace.clock(): String = DurationFormatter.playbackClock(inChapterMs.milliseconds)

/** "Ch 12 · 4:02 → Ch 14 · 0:31". Where that is too long for a line, it breaks after the arrow and nowhere else. */
@Composable
internal fun HistorySitting.placeRange(): String =
    stringResource(Res.string.history_place_range, placeText(from), placeText(to))
        .onOneLine()
        .replace("→$NO_BREAK_SPACE", "→ ")

/** This text, wrapped only as a whole. */
internal fun String.onOneLine(): String = replace(' ', NO_BREAK_SPACE)

/** What playing from [place] is called: "Play from chapter 12, 4 minutes 2 seconds". */
@Composable
internal fun playFromLabel(place: HistoryPlace): String {
    val number = place.chapterNumber
    val name = place.chapterTitle
    val isAtStart = place.inChapterMs < SECOND_MS
    return when {
        name == null && isAtStart -> stringResource(Res.string.history_play_book_start_a11y)
        name == null -> stringResource(Res.string.history_play_book_place_a11y, spokenPlace(place.inChapterMs))
        number == null && isAtStart -> stringResource(Res.string.history_play_named_start_a11y, name)
        number == null -> stringResource(Res.string.history_play_named_place_a11y, name, spokenPlace(place.inChapterMs))
        isAtStart -> stringResource(Res.string.history_play_chapter_start_a11y, number)
        else -> stringResource(Res.string.history_play_place_a11y, number, spokenPlace(place.inChapterMs))
    }
}

/** "4 minutes 2 seconds": a place is said to the second, as it is written. */
@Composable
private fun spokenPlace(ms: Long): String {
    val seconds = (ms % MINUTE_MS / SECOND_MS).toInt()
    return when {
        ms < MINUTE_MS -> {
            spokenSeconds(seconds)
        }

        seconds == 0 -> {
            spokenDuration(ms.milliseconds)
        }

        else -> {
            stringResource(
                Res.string.player_spoken_hours_minutes,
                spokenDuration(ms.milliseconds),
                spokenSeconds(seconds),
            )
        }
    }
}
