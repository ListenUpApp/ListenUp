package com.calypsan.listenup.client.widget

import com.calypsan.listenup.client.presentation.nowlistening.NowListening
import com.calypsan.listenup.client.presentation.nowlistening.NowListeningBook
import com.calypsan.listenup.client.presentation.player.ChapterName
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

internal val testStrings =
    WidgetStrings(
        startBook = "Start a book",
        startBookHint = "Pick one from your library",
        signIn = "Sign in to ListenUp",
        signInShort = "Sign in",
        signInHint = "The book you are listening to shows here.",
        playBook = "Play %1\$s",
        pauseBook = "Pause %1\$s",
        summary = "%1\$s, %2\$s, %3\$s",
        summaryWithoutAuthor = "%1\$s, %2\$s",
        partFrom = "from %1\$s",
        partOfTheBook = "Part of the book",
        untitledChapter = "Chapter %1\$d",
        wholeBook = "Whole book",
        sampleTitle = "The Long Orbit",
        sampleAuthor = "Mara Ellison",
        sampleChapter = "Perihelion",
    )

internal fun widgetBook(
    title: String,
    author: String,
    left: Duration,
    progress: Float = 0.42f,
) = NowListeningBook(
    bookId = title.lowercase().replace(' ', '-'),
    title = title,
    authorNames = author,
    coverPath = null,
    coverHash = null,
    progress = progress,
    timeLeftMs = left.inWholeMilliseconds,
)

internal val orbit = widgetBook("The Long Orbit", "Mara Ellison", 5.hours + 36.minutes)

internal val upNextBooks =
    listOf(
        widgetBook("The Salt Road", "Idris Vane", 3.hours + 32.minutes),
        widgetBook("Winter Signal", "June Okafor", 7.hours + 5.minutes),
        widgetBook("Dusk", "Tomas Reed", 33.minutes),
    )

internal fun listening(
    book: NowListeningBook = orbit,
    isPlaying: Boolean = false,
    chapter: ChapterName? = ChapterName.Titled("Perihelion"),
    upNext: List<NowListeningBook> = upNextBooks,
) = NowListening.Listening(book, chapter, isPlaying, upNext)

internal fun widgetModel(
    content: NowListening,
    usesWallpaperColors: Boolean = false,
) = WidgetModel(content, covers = emptyMap(), strings = testStrings, usesWallpaperColors = usesWallpaperColors)
