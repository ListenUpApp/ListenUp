package com.calypsan.listenup.web.features.seriesdetail

import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.presentation.seriesdetail.BookPlaceUi
import com.calypsan.listenup.client.presentation.seriesdetail.DatedBookRow
import com.calypsan.listenup.client.presentation.seriesdetail.JustLookingUi
import com.calypsan.listenup.client.presentation.seriesdetail.OrderUndoToken
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import com.calypsan.listenup.client.presentation.seriesdetail.ResumeOrderUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesCrumb
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailEvent
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderGroupUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderList
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderOptionUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesResumeUi
import com.calypsan.listenup.core.BookId

/** [groupedCosmere] and [childEra1] in the reading orders of the approved design. */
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
        canEdit: Boolean = false,
    ) = SeriesOrderOptionUi(id, name, maker, booksHere, total, isSelected, canEdit)

    /** The orders made for Cosmere, as its own page or one below it offers them. */
    fun cosmereGroup(
        options: List<SeriesOrderOptionUi>,
        isOwn: Boolean = true,
    ) = SeriesOrderGroupUi(seriesId = "cosmere", seriesName = "Cosmere", isOwn = isOwn, options = options)

    private fun twoOrders(isUltimateSelected: Boolean) =
        cosmereGroup(
            [
                option("in-world", IN_WORLD, maker = "Jess", booksHere = 18, total = 18),
                option("ultimate", ULTIMATE, isSelected = isUltimateSelected),
            ],
        )

    private fun row(
        number: Int,
        book: BookListItem,
        place: BookPlaceUi,
    ) = OrderedBookRow("entry-$number", number, book, place)

    fun eraOneBook(sequence: String) = BookPlaceUi("Mistborn Era 1", isAlsoIn = false, sequence = sequence)

    /** Cosmere in Series order, with two orders on offer. */
    fun offered(): SeriesDetailUiState.Ready =
        groupedCosmere().copy(order = SeriesOrderUi(groups = [twoOrders(isUltimateSelected = false)]))

    /** Cosmere in the Ultimate Read Order: The Hero of Ages under way at 4, The Well of Ascension outside it. */
    fun ultimate(): SeriesDetailUiState.Ready =
        groupedCosmere()
            .let { page ->
                page.copy(
                    resumeBook = page.resumeBook?.copy(order = ResumeOrderUi(ULTIMATE, 4, total = 12)),
                    order =
                        SeriesOrderUi(
                            selected = ultimateChoice,
                            groups = [twoOrders(isUltimateSelected = true)],
                            list =
                                SeriesOrderList.Numbered(
                                    name = ULTIMATE,
                                    rows =
                                        [
                                            row(
                                                1,
                                                elantrisBook,
                                                BookPlaceUi("Elantris", isAlsoIn = false, sequence = null),
                                            ),
                                            row(2, era1Books[0], eraOneBook("1")),
                                            row(
                                                3,
                                                warbreakerBook,
                                                BookPlaceUi("Cosmere", isAlsoIn = true, sequence = null),
                                            ),
                                            row(4, era1Books[2], eraOneBook("3")),
                                        ],
                                    total = 4,
                                    fullOrderOn = null,
                                    notInOrder = [era1Books[1]],
                                    isNotInOrderCollapsed = true,
                                ),
                        ),
                )
            }.withEntryProgress()

    /** Cosmere showing Jess's In-world chronology to a reader who follows [followed] there. */
    fun justLooking(
        followed: SeriesOrderChoiceUi? = ultimateChoice,
        followedName: String? = ULTIMATE,
        name: String = IN_WORLD,
    ): SeriesDetailUiState.Ready =
        ultimate().withNumbered { copy(name = name) }.let { page ->
            page.copy(
                resumeBook = page.resumeBook?.copy(order = ResumeOrderUi(name, 4, total = 12)),
                order =
                    page.order.copy(
                        selected = SeriesOrderChoiceUi.UserMade("in-world"),
                        groups =
                            [
                                cosmereGroup(
                                    [
                                        option("in-world", name, maker = "Jess", isSelected = true),
                                        option("ultimate", ULTIMATE),
                                    ],
                                ),
                            ],
                        justLooking = JustLookingUi(followed, followedName),
                    ),
            )
        }

    /** Cosmere by release date, its last book undated. */
    fun publication(): SeriesDetailUiState.Ready =
        groupedCosmere().copy(
            order =
                SeriesOrderUi(
                    selected = SeriesOrderChoiceUi.Publication,
                    list =
                        SeriesOrderList.ByPublication(
                            [
                                DatedBookRow(elantrisBook, 2005),
                                DatedBookRow(era1Books[0], 2006),
                                DatedBookRow(warbreakerBook, null),
                            ],
                        ),
                ),
        )

    /** Mistborn Era 1, a flat page, following Cosmere's order by [inheritedFrom]'s choice: two of its twelve. */
    fun eraOne(inheritedFrom: SeriesCrumb? = cosmere): SeriesDetailUiState.Ready =
        childEra1()
            .let { page ->
                page.copy(
                    order =
                        SeriesOrderUi(
                            selected = ultimateChoice,
                            inheritedFrom = inheritedFrom,
                            groups = [
                                cosmereGroup(
                                    [option("ultimate", ULTIMATE, booksHere = 2, isSelected = true)],
                                    isOwn = false,
                                ),
                            ],
                            list =
                                SeriesOrderList.Numbered(
                                    name = ULTIMATE,
                                    rows = [row(2, era1Books[0], eraOneBook("1")), row(4, era1Books[2], eraOneBook("3"))],
                                    total = 12,
                                    fullOrderOn = cosmere,
                                    notInOrder = [era1Books[1]],
                                    isNotInOrderCollapsed = true,
                                ),
                        ),
                    resumeBook = page.resumeBook?.copy(order = ResumeOrderUi(ULTIMATE, 4, total = 12)),
                )
            }.withEntryProgress()

    /** Eleven orders to pick from, the built-in two included, one with a name nobody would fit on a button. */
    fun manyOrders(): SeriesDetailUiState.Ready =
        ultimate().let { page ->
            val others = (1..8).map { option("o$it", "Reading path $it", booksHere = 5, total = 5) }
            page.copy(
                order =
                    page.order.copy(
                        groups = [cosmereGroup([option("ultimate", LONG_NAME, isSelected = true)] + others)],
                    ),
            )
        }

    /** The Hero of Ages twice, at 4 and at 9; Continue resumes the second. */
    fun heldTwice(): SeriesDetailUiState.Ready =
        ultimate()
            .withNumbered {
                copy(rows = rows + OrderedBookRow("entry-again", 9, era1Books[2], eraOneBook("3")), total = 9)
            }.let { it.copy(resumeBook = it.resumeBook?.copy(order = ResumeOrderUi(ULTIMATE, 9, total = 12))) }
            .withEntryProgress()

    /** Cosmere once its order is finished: Continue has moved on to The Well of Ascension, outside it. */
    fun pastTheOrder(): SeriesDetailUiState.Ready =
        ultimate()
            .copy(
                bookProgress = emptyMap(),
                finishedBookIds = setOf(BookId("el"), BookId("fe"), BookId("wb"), BookId("ha")),
                resumeTarget = BookId("wa"),
                resumeBook =
                    SeriesResumeUi(
                        bookId = "wa",
                        title = "The Well of Ascension",
                        seriesName = "Mistborn Era 1",
                        sequence = "2",
                        hasStarted = true,
                    ),
            ).withEntryProgress()

    /** The same page before The Hero of Ages is begun: nothing under way, and it is next. */
    fun SeriesDetailUiState.Ready.beforeStarting(): SeriesDetailUiState.Ready =
        copy(bookProgress = emptyMap(), resumeTarget = BookId("ha")).withEntryProgress()

    /** Each whole book in the order is as far along as the book is, as the ViewModel says. */
    private fun SeriesDetailUiState.Ready.withEntryProgress(): SeriesDetailUiState.Ready =
        copy(
            entryProgress =
                (order.list as? SeriesOrderList.Numbered)
                    ?.rows
                    .orEmpty()
                    .mapNotNull { row -> progressOf(row.book)?.let { row.entryId to it } }
                    .toMap(),
        )

    /** The same order with its first book at [place] and the rest after it, as a page far into a long order shows it. */
    fun SeriesDetailUiState.Ready.startingAt(place: Int): SeriesDetailUiState.Ready =
        withNumbered { copy(rows = rows.mapIndexed { index, row -> row.copy(number = place + index) }) }

    fun SeriesDetailUiState.Ready.withNumbered(
        change: SeriesOrderList.Numbered.() -> SeriesOrderList.Numbered,
    ): SeriesDetailUiState.Ready = copy(order = order.copy(list = (order.list as SeriesOrderList.Numbered).change()))

    const val LONG_NAME = "The Complete Cosmere Reading Order, Including Every Novella and Arcanum Unbounded"
}

internal fun orderFollowed(
    undo: OrderUndoToken = OrderUndoToken(),
    choice: SeriesOrderChoiceUi = CosmereOrders.ultimateChoice,
    orderName: String? = CosmereOrders.ULTIMATE,
) = SeriesDetailEvent.OrderFollowed(
    choice = choice,
    orderName = orderName,
    seriesId = "cosmere",
    seriesName = "Cosmere",
    undo = undo,
)
