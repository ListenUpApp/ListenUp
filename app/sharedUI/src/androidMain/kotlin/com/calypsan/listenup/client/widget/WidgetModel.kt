package com.calypsan.listenup.client.widget

import android.graphics.Bitmap
import com.calypsan.listenup.client.localization.words
import com.calypsan.listenup.client.presentation.nowlistening.NowListening
import com.calypsan.listenup.client.presentation.nowlistening.NowListeningBook
import com.calypsan.listenup.client.presentation.player.ChapterName
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.part_from
import listenup.composeapp.generated.resources.part_of_the_book
import listenup.composeapp.generated.resources.player_mini_chapter
import listenup.composeapp.generated.resources.player_mini_whole_book
import listenup.composeapp.generated.resources.widget_pause_book
import listenup.composeapp.generated.resources.widget_play_book
import listenup.composeapp.generated.resources.widget_sample_author
import listenup.composeapp.generated.resources.widget_sample_chapter
import listenup.composeapp.generated.resources.widget_sample_title
import listenup.composeapp.generated.resources.widget_sign_in
import listenup.composeapp.generated.resources.widget_sign_in_hint
import listenup.composeapp.generated.resources.widget_sign_in_short
import listenup.composeapp.generated.resources.widget_start_book
import listenup.composeapp.generated.resources.widget_start_book_hint
import listenup.composeapp.generated.resources.widget_summary
import listenup.composeapp.generated.resources.widget_summary_no_author
import org.jetbrains.compose.resources.getString
import java.util.Locale

/**
 * Everything the "Now listening" widget draws, loaded before it draws: Glance composes with no access to the app's
 * string catalog, and reading covers there would block it.
 *
 * @property covers decoded covers by book id; a book without one gets a generated cover.
 * @property usesWallpaperColors the app's dynamic colour setting; wallpaper colours need Android 12 as well.
 */
internal data class WidgetModel(
    val content: NowListening,
    val covers: Map<String, Bitmap>,
    val strings: WidgetStrings,
    val usesWallpaperColors: Boolean,
) {
    val isPlaying: Boolean get() = (content as? NowListening.Listening)?.isPlaying == true
}

/** The widget's words, resolved from the string catalog. The ones taking arguments are format strings. */
internal data class WidgetStrings(
    val startBook: String,
    val startBookHint: String,
    val signIn: String,
    val signInShort: String,
    val signInHint: String,
    val playBook: String,
    val pauseBook: String,
    val summary: String,
    val summaryWithoutAuthor: String,
    val partFrom: String,
    val partOfTheBook: String,
    val untitledChapter: String,
    val wholeBook: String,
    val sampleTitle: String,
    val sampleAuthor: String,
    val sampleChapter: String,
) {
    /** The line under the title: the book a part is from, or the book's authors. Null when it names none. */
    fun secondLine(book: NowListeningBook): String? =
        book.note?.words(partFrom, partOfTheBook) ?: book.authorNames.ifBlank { null }

    /** What TalkBack reads for the whole widget: title, second line and time left, the button being its own stop. */
    fun summaryOf(book: NowListeningBook): String {
        val second = secondLine(book)
        return if (second == null) {
            summaryWithoutAuthor.format(Locale.getDefault(), book.shownTitle, book.timeLeft)
        } else {
            summary.format(Locale.getDefault(), book.shownTitle, second, book.timeLeft)
        }
    }

    fun chapter(name: ChapterName): String =
        when (name) {
            is ChapterName.Titled -> name.title
            is ChapterName.Untitled -> untitledChapter.format(Locale.getDefault(), name.number)
            ChapterName.WholeBook -> wholeBook
        }
}

/** Reads [WidgetStrings] in the device's current language. */
internal suspend fun loadWidgetStrings(): WidgetStrings =
    WidgetStrings(
        startBook = getString(Res.string.widget_start_book),
        startBookHint = getString(Res.string.widget_start_book_hint),
        signIn = getString(Res.string.widget_sign_in),
        signInShort = getString(Res.string.widget_sign_in_short),
        signInHint = getString(Res.string.widget_sign_in_hint),
        playBook = getString(Res.string.widget_play_book),
        pauseBook = getString(Res.string.widget_pause_book),
        summary = getString(Res.string.widget_summary),
        summaryWithoutAuthor = getString(Res.string.widget_summary_no_author),
        partFrom = getString(Res.string.part_from),
        partOfTheBook = getString(Res.string.part_of_the_book),
        untitledChapter = getString(Res.string.player_mini_chapter),
        wholeBook = getString(Res.string.player_mini_whole_book),
        sampleTitle = getString(Res.string.widget_sample_title),
        sampleAuthor = getString(Res.string.widget_sample_author),
        sampleChapter = getString(Res.string.widget_sample_chapter),
    )
