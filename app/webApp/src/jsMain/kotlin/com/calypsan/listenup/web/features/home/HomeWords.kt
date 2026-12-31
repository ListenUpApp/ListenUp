package com.calypsan.listenup.web.features.home

import com.calypsan.listenup.client.domain.readingorder.partNote
import com.calypsan.listenup.web.features.nowplaying.PlayingPartWords
import com.calypsan.listenup.web.features.readingorder.words
import com.calypsan.listenup.client.domain.model.NextInSeries
import com.calypsan.listenup.client.domain.model.UpNextCard
import com.calypsan.listenup.client.presentation.home.TimeOfDay
import com.calypsan.listenup.client.presentation.home.groupedCount

/**
 * Every word Home shows on the web, in one place. The web keeps no string catalog; these mirror `en.json`'s `home.*`
 * English, one wording per string, so the three platforms say the same thing.
 */
internal object HomeWords {
    const val HOME = "Home"
    const val WELCOME = "Welcome"
    const val WELCOME_HEADLINE = "Pick something new"
    const val WELCOME_BODY = "Start one and it lives here, ready to pick up where you left off."
    const val GETTING_STARTED = "Getting started"
    const val NOTHING_IN_PROGRESS = "Nothing in progress"
    const val CONTINUE_LISTENING = "Continue listening"
    const val NEXT_IN_A_SERIES = "Next in a series you're reading"
    const val NEXT_IN_SERIES = "Next in the series"
    const val NEEDS_CONNECTION = "Needs a connection"
    const val NEEDS_CONNECTION_A11Y = "not downloaded, needs a connection"
    const val BROWSE_LIBRARY = "Browse the Library"
    const val DISCOVER = "Discover"
    const val PLAY = "Play"
    const val YOU_FINISHED_A_BOOK = "You finished a book"
    const val DISMISS_EVERYWHERE = "Dismiss on all your devices"
    const val PLAY_NEXT_BOOK = "Play next book"
    const val HOW_WAS_IT = "How was it?"
    const val BUILDING_TITLE = "Building your library"
    const val ARRIVING_BODY = "Your place in each book is already here; covers and titles are arriving."
    const val UP_NEXT_LOADING = "Up next, loading"
    const val LOADING_BOOKS = "Loading books"
    const val LOADING_SHELVES = "Loading shelves"
    const val SEE_ALL = "See all"
    const val SEE_ALL_SHELVES = "See all shelves"
    const val SELECT = "Select"
    const val OFFLINE_NOTICE = "Can't reach your server."
    const val OFFLINE_NOTICE_BODY = "Your library is here; playing needs the connection."
    const val RETRY = "Retry"
    const val TRY_AGAIN = "Try again"
    const val COULDNT_LOAD_HOME = "We couldn't load Home."
    const val COULDNT_LOAD_LISTENING = "Couldn't load what you're listening to"
    const val YOUR_LAST_7_DAYS = "Your last 7 days"
    const val STATS_INVITATION_BODY =
        "Your listening time, streak and favourite genres fill in here after your first book."
    const val COULDNT_LOAD_STATS = "Couldn't load your stats."

    /** The part of the day, as the greeting opens. */
    fun greeting(timeOfDay: TimeOfDay): String =
        when (timeOfDay) {
            TimeOfDay.Morning -> "Good morning"
            TimeOfDay.Afternoon -> "Good afternoon"
            TimeOfDay.Evening -> "Good evening"
            TimeOfDay.Night -> "Good night"
        }

    /** "Next in Ultimate Read Order": the next book comes from a reading order. */
    fun nextInOrder(order: String): String = "Next in $order"

    /** "from Low Water", under a story of that book; "Part of the book" under one called the same as its book. */
    fun from(
        part: String,
        book: String,
    ): String = partNote(part, book).words()

    /** "Up next · 8 of 12": an Up next card's place in its reading order. */
    fun upNextPlace(
        number: Int,
        total: Int,
    ): String = "Up next · $number of $total"

    /**
     * An Up next card's accessible name: "Up next in By lamplight: Spring Tales, book 8 of 12", or for a story
     * "Up next in By lamplight: The Ferry, from Winter Tales, 1 of 12".
     */
    fun upNextLabel(card: UpNextCard): String {
        val what =
            card.part?.let { "${it.name}, ${from(part = it.name, book = card.title)}," } ?: "${card.title}, book"
        return "Up next in ${card.orderName}: $what ${card.number} of ${card.total}"
    }

    /** What the button that plays [next] says: "Play next book", or for a story "Play next". */
    fun playNext(next: NextInSeries): String = if (next.part == null) PLAY_NEXT_BOOK else PlayingPartWords.PLAY_NEXT

    /** Its accessible name: "Play next book: Spring Tales", or "Play next: The Ferry". */
    fun playNextLabel(next: NextInSeries): String = "${playNext(next)}: ${next.name}"

    /** "Finished today", "Finished yesterday", "Finished 3 days ago". */
    fun finished(daysAgo: Int): String =
        when (daysAgo) {
            0 -> "Finished today"
            1 -> "Finished yesterday"
            else -> "Finished $daysAgo days ago"
        }

    /** "45h 30m · 6 Sep – 10 Oct", "14m · 10 Oct" within a day, or the length alone when the start is unknown. */
    fun finishedMeta(
        length: String,
        startedOn: String?,
        finishedOn: String,
    ): String = if (startedOn == null) length else "$length · ${days(startedOn, finishedOn)}"

    /** "6 Sep – 10 Oct", or that day alone when both are the same. */
    fun days(
        startedOn: String,
        finishedOn: String,
    ): String = if (startedOn == finishedOn) finishedOn else "$startedOn – $finishedOn"

    /** "Maya, Tom and 3 more finished it too", or null when nobody is named. */
    fun alsoFinished(
        names: List<String>,
        more: Int,
    ): String? {
        val named = names.filter { it.isNotBlank() }
        return when {
            named.isEmpty() -> null
            named.size == 1 && more == 0 -> "${named[0]} finished it too"
            named.size == 1 -> "${named[0]} and $more more finished it too"
            more == 0 -> "${named[0]} and ${named[1]} finished it too"
            else -> "${named[0]}, ${named[1]} and $more more finished it too"
        }
    }

    /**
     * "Lantern Coast, Book 2 · 48h 15m", "Lantern Coast · 48h 15m" without a number, or the length alone of a book in no
     * series. A story has no number: the one there is counts the book it is from.
     */
    fun seriesLine(
        next: NextInSeries,
        length: String,
    ): String {
        val number = next.sequenceLabel?.takeIf { next.part == null }?.let { "Book $it" }
        val series = listOfNotNull(next.seriesName, number).joinToString(", ").takeIf { next.seriesName.isNotBlank() }
        return listOfNotNull(series, length).joinToString(" · ")
    }

    /** "Building your library · 412 of 1,280 books": the strip's title while a scan knows both numbers. */
    fun arrivingTitle(
        done: Int,
        total: Int,
    ): String = "$BUILDING_TITLE · ${groupedCount(done)} of ${groupedCount(total)} books"
}
