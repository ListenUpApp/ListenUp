package com.calypsan.listenup.client.presentation.readingorder

import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.core.ReadingOrderEntryId

/** Finds where an entry of a reading order goes back to, whatever has become since of the entries that were above it. */
internal class EntryNeighbours {
    /** What stands in the place of an entry that left: a book's stories, or the book again once they were undone. */
    private val successors = mutableMapOf<ReadingOrderEntryId, List<ReadingOrderEntryId>>()

    /** The entries [by] stand in the place of [entryId] from now on. */
    fun replaced(
        entryId: ReadingOrderEntryId,
        by: List<ReadingOrderEntryId>,
    ) {
        successors[entryId] = by
    }

    /**
     * Which of [entries] something goes back behind that had [above] over it, the nearest first: the nearest that is
     * still there, or what stands in its place, or null when none is. A book that was itself put back since is known by
     * its book, its entry being new.
     */
    fun nearest(
        above: List<ReadingOrderEntry>,
        entries: List<ReadingOrderEntry>,
    ): ReadingOrderEntry? {
        val byId = entries.associateBy { it.id }
        return above.firstNotNullOfOrNull { wanted ->
            standingFor(wanted.id, byId)
                ?: entries.firstOrNull { entry ->
                    wanted is ReadingOrderEntry.WholeBook && entry is ReadingOrderEntry.WholeBook &&
                        entry.bookId == wanted.bookId
                }
        }
    }

    private fun standingFor(
        entryId: ReadingOrderEntryId,
        entries: Map<ReadingOrderEntryId, ReadingOrderEntry>,
    ): ReadingOrderEntry? =
        entries[entryId]
            ?: successors[entryId].orEmpty().asReversed().firstNotNullOfOrNull { standingFor(it, entries) }
}
