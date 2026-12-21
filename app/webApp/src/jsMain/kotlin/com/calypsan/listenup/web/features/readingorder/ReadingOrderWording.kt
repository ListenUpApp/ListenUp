package com.calypsan.listenup.web.features.readingorder

import com.calypsan.listenup.client.presentation.readingorder.AddBooksGroupUi
import com.calypsan.listenup.client.presentation.readingorder.AddableBookUi
import com.calypsan.listenup.client.presentation.readingorder.OrderFollowersUi
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorEvent
import com.calypsan.listenup.web.features.seriesdetail.facts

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

internal fun addBooksLabel(count: Int): String = if (count == 1) "Add 1 book" else "Add $count books"

/** "Mistborn › Mistborn Era 1", "Also in Cosmere", or null when the one group there is needs no heading. */
internal fun AddBooksGroupUi.heading(): String? =
    when {
        path.isEmpty() -> null
        isAlsoIn -> "Also in ${path.last()}"
        else -> path.joinToString(" › ")
    }

/** "In the order · 2", "Book 3.5 · will be added at the end", "Book 4", or nothing to add to the title. */
internal fun AddableBookUi.detail(): String {
    val place = numberInOrder
    return if (place != null) {
        "In the order · $place"
    } else {
        facts(sequence?.let { "Book $it" }, "will be added at the end".takeIf { isSelected })
    }
}

/** Who a deletion sends back to Series order: one whole sentence for each case. */
internal fun deletionBody(
    followers: OrderFollowersUi,
    seriesName: String,
): String {
    val back = "go back to Series order for $seriesName."
    return when (followers) {
        OrderFollowersUi.Counting,
        OrderFollowersUi.Unknown,
        -> {
            "Anyone who follows it will $back $THEIR_BOOKS"
        }

        OrderFollowersUi.Nobody -> {
            "No one follows it. Books and listening progress stay as they are."
        }

        OrderFollowersUi.OnlyYou -> {
            "Only you follow it. You'll $back Your books and listening progress stay as they are."
        }

        OrderFollowersUi.OnePerson -> {
            "1 person follows it. They'll $back $THEIR_BOOKS"
        }

        is OrderFollowersUi.People -> {
            val people = "${followers.count} people follow it" + if (followers.includesYou) ", you included." else "."
            "$people They'll $back $THEIR_BOOKS"
        }
    }
}

private const val THEIR_BOOKS = "Their books and listening progress stay as they are."
