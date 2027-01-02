package com.calypsan.listenup.client.presentation.seriesdetail

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.client.data.repository.SeriesLineageResolver
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.BookSeries
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.Series
import com.calypsan.listenup.client.domain.model.User
import com.calypsan.listenup.client.domain.model.SeriesBookRef
import com.calypsan.listenup.client.domain.model.SeriesHierarchy
import com.calypsan.listenup.client.domain.model.SeriesWithBooks
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.core.Timestamp
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** The Cosmere page in Series order. */
internal val SERIES_ORDER: List<String> =
    ["final-empire", "well", "alloy", "secret-history", "elantris", "warbreaker"]

internal val library: List<BookListItem> =
    [
        book("final-empire", "era1", 1.0, 2006),
        book("well", "era1", 2.0, 2007),
        book("alloy", "era2", 1.0, 2011),
        book("secret-history", "mistborn", null, null),
        book("elantris", "cosmere", null, 2005),
        book("warbreaker", "cosmere", null, 2009),
    ]

internal val cosmereSeries: List<Series> =
    [
        Series(SeriesId("cosmere"), "Cosmere"),
        Series(SeriesId("mistborn"), "Mistborn", parentId = SeriesId("cosmere"), parentPosition = 0),
        Series(SeriesId("era1"), "Mistborn Era 1", parentId = SeriesId("mistborn"), parentPosition = 0),
        Series(SeriesId("era2"), "Mistborn Era 2", parentId = SeriesId("mistborn"), parentPosition = 1),
    ]

internal fun hierarchyOf(
    books: List<BookListItem>,
    series: List<Series> = cosmereSeries,
) = SeriesHierarchy(
    series = series,
    memberships = books.flatMap { book -> book.series.map { SeriesBookRef(it.seriesId, book.id.value) } },
)

internal fun SeriesHierarchy.seriesWithBooks(
    id: String,
    books: List<BookListItem>,
): SeriesWithBooks? =
    byId(id)?.let { series ->
        val sequences =
            books
                .associate { book ->
                    book to book.series.firstOrNull { it.seriesId == id }
                }.filterValues { it != null }
        SeriesWithBooks(
            series,
            sequences.keys.toList(),
            sequences.entries.associate { it.key.id.value to it.value?.sequence },
        )
    }

/**
 * A series repository over [books], which a test may change while a page is open. [held] books are in each series'
 * list but not in the hierarchy, which is how a book held for review reaches a page.
 */
internal fun cosmereRepository(
    books: MutableStateFlow<List<BookListItem>>,
    held: Set<String> = emptySet(),
    series: List<Series> = cosmereSeries,
): SeriesRepository =
    mock {
        every { observeHierarchy() } returns
            books.map { all -> hierarchyOf(all.filter { it.id.value !in held }, series) }
        every { observeSeriesWithBooks(any()) } calls
            { [id: String] -> books.map { hierarchyOf(it, series).seriesWithBooks(id, it) } }
        every { observeSeriesLineage(any()) } calls
            { [id: String] ->
                books.map { library ->
                    val hierarchy = hierarchyOf(library, series)
                    SeriesLineageResolver(hierarchy.series)
                        .resolve(id, library.filter { it.id.value in hierarchy.subtreeBookIds(id) })
                }
            }
    }

/** The signed-in reader. */
internal fun reader(
    id: String,
    isAdmin: Boolean = false,
) = User(
    id = UserId(id),
    email = "$id@example.com",
    displayName = id,
    isAdmin = isAdmin,
    createdAtMs = 0,
    updatedAtMs = 0,
)

internal val ReadingOrder.choice get() = ReadingOrderChoice.UserMade(id)

internal fun order(
    id: String,
    seriesId: String,
    name: String,
    makerName: String,
    vararg books: String,
) = ReadingOrder(
    id = ReadingOrderId(id),
    seriesId = SeriesId(seriesId),
    name = name,
    createdBy = "maker",
    makerName = makerName,
    lastChangedAt = 0,
    entries = books.mapIndexed { index, book -> ReadingOrderEntry(ReadingOrderEntryId("$id-$index"), BookId(book)) },
)

internal fun book(
    id: String,
    seriesId: String,
    sequence: Double?,
    year: Int?,
) = BookListItem(
    id = BookId(id),
    libraryId = LibraryId("library"),
    folderId = FolderId("folder"),
    title = id,
    authors = [],
    narrators = [],
    duration = 3_600_000,
    coverPath = null,
    addedAt = Timestamp(0),
    updatedAt = Timestamp(0),
    series = [BookSeries(seriesId = seriesId, seriesName = seriesId, sequence = sequence)],
    publishYear = year,
)
