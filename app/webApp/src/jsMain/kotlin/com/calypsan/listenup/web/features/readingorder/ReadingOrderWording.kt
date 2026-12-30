package com.calypsan.listenup.web.features.readingorder

import com.calypsan.listenup.client.presentation.readingorder.AddBooksGroupUi
import com.calypsan.listenup.client.presentation.readingorder.AddBooksUiState
import com.calypsan.listenup.client.presentation.readingorder.AddableBookUi
import com.calypsan.listenup.client.presentation.readingorder.OrderFollowersUi
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorEvent
import com.calypsan.listenup.web.features.seriesdetail.authorAndLength
import com.calypsan.listenup.web.features.seriesdetail.facts
import com.calypsan.listenup.web.features.seriesdetail.fromSeries

// What the reading-order editor says: en.json's `series.order_*`, word for word.

/** What a move is announced as, or null for an event that is said in a toast instead. */
internal fun spoken(event: ReadingOrderEditorEvent): String? =
    when (event) {
        is ReadingOrderEditorEvent.Moved -> {
            "${event.title}, position ${event.position} of ${event.total}"
        }

        is ReadingOrderEditorEvent.Lifted -> {
            "${event.title}, lifted. Position ${event.position} of ${event.total}."
        }

        is ReadingOrderEditorEvent.Dropped -> {
            "${event.title}, dropped. Position ${event.position} of ${event.total}."
        }

        is ReadingOrderEditorEvent.LiftCancelled -> {
            "${event.title}, back at position ${event.position} of ${event.total}."
        }

        is ReadingOrderEditorEvent.Removed,
        is ReadingOrderEditorEvent.BooksAdded,
        is ReadingOrderEditorEvent.Deleted,
        ReadingOrderEditorEvent.Finished,
        -> {
            null
        }
    }

internal fun booksAdded(count: Int): String = if (count == 1) "Added 1 book" else "Added $count books"

/** "Add 2 books", "Add 2 parts", or "Add 3 to the order" for some of each. */
internal fun addLabel(state: AddBooksUiState.Ready): String {
    val count = state.selectedCount
    return when (state.selectedParts) {
        0 -> if (count == 1) "Add 1 book" else "Add $count books"
        count -> "Add ${partCount(count)}"
        else -> "Add $count to the order"
    }
}

/** "Mistborn › Mistborn Era 1", "Also in Cosmere", or "From Cosmere" for the one group of a series without sub-series. */
internal fun AddBooksGroupUi.heading(seriesName: String): String =
    when {
        path.isEmpty() -> fromSeries(seriesName)
        isAlsoIn -> "Also in ${path.last()}"
        else -> path.joinToString(" › ")
    }

/** "In the order · 2", "Book 3.5 · will be added at the end", "Book 4", or nothing to add to the title. */
internal fun AddableBookUi.detail(): String {
    val place = numberInOrder
    return if (place != null) {
        "In the order · $place"
    } else {
        facts(sequence?.let { "Book $it" }, AT_THE_END.takeIf { isSelected })
    }
}

/** "Mara Quill · 6h 2m", and whether it goes in: a book from another series is told apart by who wrote it. */
internal fun AddableBookUi.detailFromElsewhere(): String =
    facts(authorAndLength(book), numberInOrder?.let { "In the order · $it" } ?: AT_THE_END.takeIf { isSelected })

/** What deleting does to the people who follow the order: one whole sentence for each case. */
internal fun deletionBody(followers: OrderFollowersUi): String =
    when (followers) {
        OrderFollowersUi.Counting,
        OrderFollowersUi.Unknown,
        -> {
            "Anyone who follows it will stop following it. $THEIR_BOOKS"
        }

        OrderFollowersUi.Nobody -> {
            "No one follows it. Books and listening progress stay as they are."
        }

        OrderFollowersUi.OnlyYou -> {
            "Only you follow it. You'll stop following it. $YOUR_BOOKS"
        }

        OrderFollowersUi.OnePerson -> {
            "1 person follows it. They'll stop following it. $THEIR_BOOKS"
        }

        is OrderFollowersUi.People -> {
            if (followers.includesYou) {
                "${followers.count} people follow it, you included. You'll all stop following it. $YOUR_BOOKS"
            } else {
                "${followers.count} people follow it. They'll stop following it. $THEIR_BOOKS"
            }
        }
    }

/** The note under the series' name: who can choose the order, and where its books can come from. */
internal fun whoCanChoose(
    seriesName: String,
    hasSubSeries: Boolean,
): String {
    val everyone = "Everyone who can see $seriesName can choose this order."
    return if (hasSubSeries) "Books can come from $seriesName and its sub-series. $everyone" else everyone
}

private const val AT_THE_END = "will be added at the end"

private const val THEIR_BOOKS = "Their books and listening progress stay as they are."

private const val YOUR_BOOKS = "Your books and listening progress stay as they are."
