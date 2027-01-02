package com.calypsan.listenup.client.appfunctions

import android.app.PendingIntent
import androidx.appfunctions.AppFunctionSerializable

/** An audiobook in the user's ListenUp library that matches a search. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AudiobookMatch(
    /** The audiobook's ID. */
    val bookId: String,
    /** The audiobook's title. */
    val title: String,
    /** The audiobook's authors, in credit order. Empty when it credits none. */
    val authors: List<String>,
    /** The name of the series the audiobook belongs to, or null when it belongs to none. */
    val series: String?,
    /** The audiobook's number within its series, such as "3" or "1.5", or null when it has none. */
    val seriesPosition: String?,
    /** How much of the audiobook the user has listened to, from 0 (not started) to 100 (finished). */
    val progressPercent: Int,
    /** Whether the whole audiobook is downloaded to this device, so it plays without a connection. */
    val isDownloaded: Boolean,
)

/** An audiobook the user has started and not finished. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AudiobookInProgress(
    /** The audiobook's ID. */
    val bookId: String,
    /** The name of the story in the audiobook that playing it goes on with, or the audiobook's title when it is in none. */
    val title: String,
    /** The audiobook's authors, in credit order. */
    val authors: List<String>,
    /** How much of what the title names the user has listened to, from 1 to 99. 0 when its length isn't known yet. */
    val progressPercent: Int,
    /** How much listening is left of what the title names, at normal speed, in seconds. 0 when its length isn't known. */
    val remainingSeconds: Long,
    /** Whether the whole audiobook is downloaded to this device, so it plays without a connection. */
    val isDownloaded: Boolean,
)

/** The user's own listening over the last seven days, and their listening streaks. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class ListeningStats(
    /** How many days in a row, up to today, the user has listened. */
    val currentStreakDays: Int,
    /** The most days in a row the user has ever listened. */
    val longestStreakDays: Int,
    /** How long the user listened over the last seven days, today included, in seconds. */
    val totalSecondsThisWeek: Long,
    /** Up to three genres the user listened to most over the last seven days, most listened first. */
    val topGenres: List<String>,
)

/** One of the user's own shelves: a list of audiobooks they keep. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class UserShelf(
    /** The shelf's ID. */
    val shelfId: String,
    /** The shelf's name. */
    val name: String,
    /** How many audiobooks are on the shelf. */
    val bookCount: Int,
    /** Whether only the user can see the shelf. When false, other listeners on the server can see it too. */
    val isPrivate: Boolean,
)

/** An audiobook on one of the user's shelves, after it was asked to be added. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class ShelfAddition(
    /** The ID of the shelf the audiobook is on. */
    val shelfId: String,
    /** The name of the shelf the audiobook is on. */
    val shelfName: String,
    /** The ID of the audiobook. */
    val bookId: String,
    /** Whether the audiobook was already on the shelf, so nothing changed. */
    val wasAlreadyOnShelf: Boolean,
)

/** The sleep timer, as it was just set, and the audiobook it was set for. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class SleepTimerSetting(
    /** The ID of the audiobook in ListenUp's player, which the timer runs for. */
    val bookId: String,
    /** The name of the story of it that is loaded, else that audiobook's title. Null when ListenUp has none for it. */
    val bookTitle: String?,
    /** Minutes until playback stops, or null when it stops at the end of the current chapter instead. */
    val minutes: Int?,
    /** Whether playback stops at the end of the current chapter. */
    val untilEndOfChapter: Boolean,
)

/** The speed the audiobook in ListenUp's player now plays at. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class PlaybackSpeed(
    /** The ID of the audiobook in ListenUp's player. */
    val bookId: String,
    /** The name of the story of it that is loaded, else that audiobook's title. Null when ListenUp has none for it. */
    val bookTitle: String?,
    /** The playback speed, where 1.0 is normal speed. */
    val speed: Float,
)

/** The chapter of the audiobook in ListenUp's player that playback moved to. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class ChapterPosition(
    /** The ID of the audiobook in ListenUp's player. */
    val bookId: String,
    /** The name of the story of it that is loaded, else that audiobook's title. Null when ListenUp has none for it. */
    val bookTitle: String?,
    /** The number shown in ListenUp, counted within the current book. */
    val chapterNumber: Int,
    /** The chapter's title. */
    val chapterTitle: String,
    /** How many numbered chapters the current book has. */
    val chapterCount: Int,
)

/** What happened when an audiobook was asked to play. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AudiobookPlayback(
    /** The ID of the audiobook that was asked to play. */
    val bookId: String,
    /** Whether the audiobook is playing now. */
    val isPlaying: Boolean,
    /** Opens ListenUp and plays the audiobook there; present only when it is not playing yet. */
    val openListenUpToPlay: PendingIntent?,
)

/** What happened when the user's listening was asked to resume. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class ListeningResumption(
    /** The ID of the audiobook that was resumed, or null when the user has nothing to resume. */
    val bookId: String?,
    /** The name of the story that was resumed, else the audiobook's title. Null when there is nothing or ListenUp has none. */
    val bookTitle: String?,
    /** Whether the audiobook is playing now. */
    val isPlaying: Boolean,
    /** Opens ListenUp and plays the audiobook there; present only when it is not playing yet. */
    val openListenUpToPlay: PendingIntent?,
)
