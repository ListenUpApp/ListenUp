package com.calypsan.listenup.client.presentation.seriesdetail

import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.Series
import com.calypsan.listenup.core.SeriesId

/*
 * harbour ─┬─ lantern ─┬─ lantern1 (old-quay, north-pier)
 *          │           ├─ lantern2 (glass-boats)
 *          │           └─ fog-signals
 *          └─ salt-road, tide-tables
 */
internal val harbourSeries: List<Series> =
    [
        Series(SeriesId("harbour"), "Harbour Tales"),
        Series(SeriesId("lantern"), "Lantern Street", parentId = SeriesId("harbour"), parentPosition = 0),
        Series(SeriesId("lantern1"), "Lantern Street, first row", parentId = SeriesId("lantern"), parentPosition = 0),
        Series(SeriesId("lantern2"), "Lantern Street, second row", parentId = SeriesId("lantern"), parentPosition = 1),
    ]

internal val harbourLibrary: List<BookListItem> =
    [
        book("old-quay", "lantern1", 1.0, 2006),
        book("north-pier", "lantern1", 2.0, 2007),
        book("glass-boats", "lantern2", 1.0, 2011),
        book("fog-signals", "lantern", null, null),
        book("salt-road", "harbour", null, 2005),
        book("tide-tables", "harbour", null, 2009),
    ]

/** Four books of the harbour: "ultimate-0" to "ultimate-3". */
internal val harbourOrder: ReadingOrder =
    order("ultimate", "harbour", "All of the harbour", "Jess", "salt-road", "old-quay", "fog-signals", "glass-boats")
