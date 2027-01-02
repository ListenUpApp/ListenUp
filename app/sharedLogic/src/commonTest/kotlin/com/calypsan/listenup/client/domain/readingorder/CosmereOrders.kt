package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.model.Series
import com.calypsan.listenup.client.domain.model.SeriesBookRef
import com.calypsan.listenup.client.domain.model.SeriesHierarchy
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId

/*
 * The Cosmere library these tests read:
 *
 * cosmere ─┬─ mistborn ─┬─ era1 (final-empire, well, hero)
 *          │            └─ era2 (alloy, shadows)
 *          ├─ stormlight (way-of-kings, words)
 *          └─ elantris, warbreaker
 */

internal val COSMERE = SeriesId("cosmere")
internal val MISTBORN = SeriesId("mistborn")
internal val ERA1 = SeriesId("era1")
internal val ERA2 = SeriesId("era2")
internal val STORMLIGHT = SeriesId("stormlight")

internal val MEMBERSHIPS: List<SeriesBookRef> =
    [
        SeriesBookRef("era1", "final-empire"),
        SeriesBookRef("era1", "well"),
        SeriesBookRef("era1", "hero"),
        SeriesBookRef("era2", "alloy"),
        SeriesBookRef("era2", "shadows"),
        SeriesBookRef("stormlight", "way-of-kings"),
        SeriesBookRef("stormlight", "words"),
        SeriesBookRef("cosmere", "elantris"),
        SeriesBookRef("cosmere", "warbreaker"),
    ]

/** Eight of the Cosmere's nine books; Mistborn's are its 2nd, 3rd, 4th and 8th. */
internal val ultimate =
    order(
        "ultimate",
        COSMERE,
        "elantris",
        "final-empire",
        "well",
        "hero",
        "warbreaker",
        "way-of-kings",
        "words",
        "alloy",
        name = "Ultimate Read Order",
    )

internal val ReadingOrder.choice get() = ReadingOrderChoice.UserMade(id)

internal fun ShownOrder.UserMade.numbered(): List<Pair<Int, String>> = places.map { it.number to it.bookId.value }

internal fun order(
    id: String,
    seriesId: SeriesId,
    vararg books: String,
    name: String = id,
) = ReadingOrder(
    id = ReadingOrderId(id),
    seriesId = seriesId,
    name = name,
    createdBy = "maker",
    makerName = null,
    lastChangedAt = 0,
    entries = books.mapIndexed { index, book -> ReadingOrderEntry(ReadingOrderEntryId("$id-$index"), BookId(book)) },
)

internal fun resolver(
    orders: List<ReadingOrder> = [],
    choices: Map<SeriesId, ReadingOrderChoice> = emptyMap(),
    memberships: List<SeriesBookRef> = MEMBERSHIPS,
    readable: Set<BookId> = emptySet(),
) = ReadingOrderResolver(cosmereHierarchy(memberships), ReadingOrders(orders, choices, readable))

internal fun cosmereHierarchy(memberships: List<SeriesBookRef> = MEMBERSHIPS): SeriesHierarchy {
    fun series(
        id: SeriesId,
        name: String,
        parent: SeriesId? = null,
        position: Int? = null,
    ) = Series(id = id, name = name, parentId = parent, parentPosition = position)

    return SeriesHierarchy(
        series =
            [
                series(COSMERE, "Cosmere"),
                series(MISTBORN, "Mistborn", COSMERE, 0),
                series(ERA1, "Mistborn Era 1", MISTBORN, 0),
                series(ERA2, "Mistborn Era 2", MISTBORN, 1),
                series(STORMLIGHT, "Stormlight", COSMERE, 1),
            ],
        memberships = memberships,
    )
}
