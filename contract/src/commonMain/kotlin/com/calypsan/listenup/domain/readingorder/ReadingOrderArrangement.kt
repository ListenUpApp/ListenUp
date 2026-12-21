package com.calypsan.listenup.domain.readingorder

/**
 * The one rule for rearranging a reading order (#962), shared by client and server so a rearrangement made
 * offline reads the same on the device as it will once the server has applied it.
 */
object ReadingOrderArrangement {
    /**
     * [current] rearranged so that the [requested] entries come in that sequence. Both are entry ids.
     *
     * Whoever asks may not see every entry, and another device may have added one since they looked. So an entry
     * the request doesn't name stays right behind the entry it follows now, a run of them together and in order,
     * and any at the front stay at the front. Ids that are not in [current], and repeats, are ignored.
     */
    fun arrange(
        current: List<String>,
        requested: List<String>,
    ): List<String> {
        val present = current.toSet()
        // Each listed entry with the run behind it. Null leads the run at the front.
        val front: List<String?> = [null]
        val runs =
            (front + requested.filter { it in present })
                .distinct()
                .associateWith { mutableListOf<String>() }
        var leader: String? = null
        for (id in current) {
            if (id in runs) leader = id else runs.getValue(leader) += id
        }
        return runs.flatMap { [first, behind] -> listOfNotNull(first) + behind }
    }
}
