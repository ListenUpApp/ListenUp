package com.calypsan.listenup.client.features.seriesdetail

import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.client.presentation.seriesdetail.BookPlaceUi
import com.calypsan.listenup.client.presentation.seriesdetail.DatedBookRow
import com.calypsan.listenup.client.presentation.seriesdetail.EntryProgressUi
import com.calypsan.listenup.client.presentation.seriesdetail.JustLookingUi
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedPartUi
import com.calypsan.listenup.client.presentation.seriesdetail.ResumeOrderUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesCrumb
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderGroupUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderList
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderOptionUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderUi
import kotlin.time.Duration.Companion.hours

/** [Cosmere]'s pages in the reading orders of the design canvas. */
internal object CosmereOrders {
    const val ULTIMATE = "Ultimate Read Order"
    const val IN_WORLD = "In-world chronology"
    val ultimateChoice = SeriesOrderChoiceUi.UserMade("ultimate")
    val cosmere = SeriesCrumb("cosmere", "Cosmere")

    fun option(
        id: String,
        name: String,
        maker: String? = "Simon",
        booksHere: Int = 12,
        total: Int = 12,
        isSelected: Boolean = false,
    ) = SeriesOrderOptionUi(id, name, maker, booksHere, total, isSelected)

    fun row(
        number: Int,
        book: BookListItem,
        place: BookPlaceUi,
        entryId: String = "entry-$number",
    ) = OrderedBookRow(entryId, number, book, place)

    /** A story of [book], as an entry of its own. */
    fun story(
        number: Int,
        name: String,
        book: BookListItem,
        chapters: ShownChapters?,
        hasLostChapters: Boolean = false,
    ) = OrderedBookRow(
        entryId = "entry-$number",
        number = number,
        book = book,
        place = BookPlaceUi("Cosmere", isAlsoIn = true, sequence = null),
        part = OrderedPartUi(name, chapters, durationMs = 6.hours.inWholeMilliseconds, hasLostChapters),
        note = if (name == book.title) EntryNote.PartOfTheBook else EntryNote.FromBook(book.title),
    )

    /** What [Cosmere.parentPage] says of its books, for the entries that hold them. */
    private fun progressOf(rows: List<OrderedBookRow>): Map<String, EntryProgressUi> {
        val page = Cosmere.parentPage()
        return rows
            .mapNotNull { row ->
                val begun = page.bookProgress[row.book.id]
                when {
                    row.book.id in page.finishedBookIds -> {
                        row.entryId to EntryProgressUi.Finished
                    }

                    begun != null -> {
                        row.entryId to
                            begun.let { EntryProgressUi.InProgress(it.percent, it.fraction, it.remainingMs) }
                    }

                    else -> {
                        null
                    }
                }
            }.toMap()
    }

    private val era1One = BookPlaceUi("Mistborn Era 1", isAlsoIn = false, sequence = "1")
    private val era1Three = BookPlaceUi("Mistborn Era 1", isAlsoIn = false, sequence = "3")

    private val ultimateRows =
        [
            row(1, Cosmere.elantris, BookPlaceUi("Elantris", false, null)),
            row(2, Cosmere.finalEmpire, era1One),
            row(3, Cosmere.heroOfAges, era1Three),
        ]

    /** Two orders made for Cosmere, [selected] showing. */
    private fun cosmereGroup(isUltimateSelected: Boolean) =
        SeriesOrderGroupUi(
            seriesId = "cosmere",
            seriesName = "Cosmere",
            isOwn = true,
            options =
                [
                    option("in-world", IN_WORLD, maker = "Jess", booksHere = 18, total = 18),
                    option("ultimate", ULTIMATE, isSelected = isUltimateSelected),
                ],
        )

    /** Cosmere in Series order, with two orders on offer. */
    val offered = Cosmere.parentPage().copy(order = SeriesOrderUi(groups = [cosmereGroup(isUltimateSelected = false)]))

    /** Cosmere in the Ultimate Read Order: Elantris finished, The Hero of Ages under way, Warbreaker outside it. */
    val ultimate: SeriesDetailUiState.Ready =
        Cosmere.parentPage().let { page ->
            page.copy(
                resumeBook = page.resumeBook?.copy(order = ResumeOrderUi(ULTIMATE, 3, total = 12)),
                entryProgress = progressOf(ultimateRows),
                order =
                    SeriesOrderUi(
                        selected = ultimateChoice,
                        groups = [cosmereGroup(isUltimateSelected = true)],
                        list =
                            SeriesOrderList.Numbered(
                                name = ULTIMATE,
                                rows = ultimateRows,
                                total = 3,
                                fullOrderOn = null,
                                notInOrder = [Cosmere.warbreaker],
                                isNotInOrderCollapsed = true,
                            ),
                    ),
            )
        }

    /**
     * Cosmere showing [IN_WORLD] without the reader following it. They follow [followed] there, called [followedName]
     * when someone made it.
     */
    fun justLooking(
        followed: SeriesOrderChoiceUi? = ultimateChoice,
        followedName: String? = ULTIMATE.takeIf { followed == ultimateChoice },
        followedInheritedFrom: SeriesCrumb? = null,
    ): SeriesDetailUiState.Ready =
        ultimate.copy(
            order =
                ultimate.order.copy(
                    selected = SeriesOrderChoiceUi.UserMade("in-world"),
                    groups =
                        [
                            ultimate.order.groups.single().copy(
                                options =
                                    [
                                        option(
                                            "in-world",
                                            IN_WORLD,
                                            maker = "Jess",
                                            booksHere = 18,
                                            total = 18,
                                            isSelected = true,
                                        ),
                                        option("ultimate", ULTIMATE),
                                    ],
                            ),
                        ],
                    justLooking = JustLookingUi(followed, followedName, followedInheritedFrom),
                ),
        )

    fun withList(change: SeriesOrderList.Numbered.() -> SeriesOrderList.Numbered): SeriesDetailUiState.Ready =
        ultimate.copy(order = ultimate.order.copy(list = (ultimate.order.list as SeriesOrderList.Numbered).change()))

    /** Cosmere by release date, its last book undated. */
    val publication =
        Cosmere.parentPage().copy(
            order =
                SeriesOrderUi(
                    selected = SeriesOrderChoiceUi.Publication,
                    list =
                        SeriesOrderList.ByPublication(
                            [
                                DatedBookRow(Cosmere.elantris, 2005),
                                DatedBookRow(Cosmere.finalEmpire, 2006),
                                DatedBookRow(Cosmere.heroOfAges, 2008),
                                DatedBookRow(Cosmere.warbreaker, null),
                            ],
                        ),
                ),
        )

    /** Mistborn Era 1, a flat page, following Cosmere's order by [inheritedFrom]'s choice: two of its twelve. */
    fun eraOne(inheritedFrom: SeriesCrumb? = cosmere) =
        Cosmere.childPage.copy(
            order =
                SeriesOrderUi(
                    selected = ultimateChoice,
                    inheritedFrom = inheritedFrom,
                    groups =
                        [
                            SeriesOrderGroupUi(
                                seriesId = "cosmere",
                                seriesName = "Cosmere",
                                isOwn = false,
                                options = [option("ultimate", ULTIMATE, booksHere = 2, isSelected = true)],
                            ),
                        ],
                    list =
                        SeriesOrderList.Numbered(
                            name = ULTIMATE,
                            rows = [row(2, Cosmere.finalEmpire, era1One), row(4, Cosmere.heroOfAges, era1Three)],
                            total = 12,
                            fullOrderOn = cosmere,
                            notInOrder = [],
                            isNotInOrderCollapsed = true,
                        ),
                ),
            resumeBook =
                Cosmere.childPageUnderWay.resumeBook?.copy(
                    bookId = "fe",
                    title = "The Final Empire",
                    sequence = "1",
                    hasStarted = false,
                    order = ResumeOrderUi(ULTIMATE, 2, total = 12),
                ),
        )
}
