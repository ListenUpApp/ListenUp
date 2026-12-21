package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.Series
import com.calypsan.listenup.client.domain.model.SeriesBookRef
import com.calypsan.listenup.client.domain.model.SeriesHierarchy
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.Timestamp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

private const val MAKER = "maker"
private const val CHANGED_AT = 100L

/** Who may edit a reading order, and which new books its maker is told about. */
class ReadingOrderEditingTest :
    FunSpec({
        [
            Reader("the maker", MAKER, isAdmin = false, canMake = true) to true,
            Reader("a maker who lost the permission", MAKER, isAdmin = false, canMake = false) to false,
            Reader("another member who may make orders", "other", isAdmin = false, canMake = true) to false,
            Reader("an admin who isn't the maker", "admin", isAdmin = true, canMake = true) to true,
            Reader("an admin whose own switch is off", "admin", isAdmin = true, canMake = false) to true,
            Reader("nobody signed in", null, isAdmin = false, canMake = true) to false,
        ].forEach { [reader, mayEdit] ->
            test("${reader.who} ${if (mayEdit) "may" else "may not"} edit the order") {
                canEdit(order(), reader.userId, reader.isAdmin, reader.canMake) shouldBe mayEdit
            }
        }

        test("a book that came after the order's last change and isn't in it is new") {
            val books = [book("before", 99), book("same-instant", CHANGED_AT), book("after", 101), book("later", 200)]

            newBooks(order(), books) shouldContainExactly ["after", "later"]
        }

        test("a new book already in the order isn't new to it") {
            newBooks(order("after"), [book("after", 101), book("later", 200)]) shouldContainExactly ["later"]
        }

        test("a later change to the order clears them all") {
            newBooks(order().copy(lastChangedAt = 200), [book("after", 101), book("later", 200)]).shouldBeEmpty()
        }

        test("held and hidden books, which the hierarchy leaves out, are never mentioned") {
            // "held" and "hidden" reached the device, but neither has a place in the hierarchy the reader sees.
            val library = [book("seen", 101), book("held", 101), book("hidden", 101)]
            val hierarchy =
                SeriesHierarchy(
                    series = [Series(id = SeriesId("cosmere"), name = "Cosmere")],
                    memberships = [SeriesBookRef("cosmere", "seen")],
                )
            val visible = hierarchy.subtreeBookIds("cosmere")

            newBooks(order("hidden"), library.filter { it.id.value in visible }) shouldContainExactly ["seen"]
        }

        [
            Reader("an admin who isn't the maker", "admin", isAdmin = true, canMake = true) to false,
            Reader("a maker who lost the permission", MAKER, isAdmin = false, canMake = false) to false,
            Reader("another member", "other", isAdmin = false, canMake = true) to false,
            Reader("the maker, an admin whose own switch is off", MAKER, isAdmin = true, canMake = false) to true,
        ].forEach { [reader, isTold] ->
            test("${reader.who} ${if (isTold) "is" else "isn't"} told about new books") {
                newBooksSince(order(), [book("after", 101)], reader.userId, reader.isAdmin, reader.canMake)
                    .isNotEmpty() shouldBe isTold
            }
        }
    })

private data class Reader(
    val who: String,
    val userId: String?,
    val isAdmin: Boolean,
    val canMake: Boolean,
)

private fun newBooks(
    order: ReadingOrder,
    books: List<BookListItem>,
) = newBooksSince(order, books, MAKER, isAdmin = false, canMake = true).map { it.id.value }

private fun order(vararg books: String) =
    ReadingOrder(
        id = ReadingOrderId("ro"),
        seriesId = SeriesId("cosmere"),
        name = "Mine",
        createdBy = MAKER,
        makerName = null,
        lastChangedAt = CHANGED_AT,
        entries = books.map { ReadingOrderEntry(ReadingOrderEntryId("e-$it"), BookId(it)) },
    )

private fun book(
    id: String,
    addedAt: Long,
) = BookListItem(
    id = BookId(id),
    libraryId = LibraryId("library"),
    folderId = FolderId("folder"),
    title = id,
    authors = [],
    narrators = [],
    duration = 1,
    coverPath = null,
    addedAt = Timestamp(addedAt),
    updatedAt = Timestamp(addedAt),
)
