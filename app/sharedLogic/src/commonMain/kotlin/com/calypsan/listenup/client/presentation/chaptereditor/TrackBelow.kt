package com.calypsan.listenup.client.presentation.chaptereditor

import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.client.domain.chapter.hasItsPartsName
import com.calypsan.listenup.client.domain.chapter.mergesIntoItsPart
import com.calypsan.listenup.client.domain.model.Chapter

/**
 * What becomes of the track below a part's marker, the chapter that opens the part, and who decided it.
 *
 * @property choice what is set, by hand unless it is [PartOpening.AUTOMATIC].
 * @property isMerged whether the track is shown as the part's header.
 * @property namesMatch whether the track has the part's name, which is what Automatic goes by.
 */
data class TrackBelow(
    val choice: PartOpening,
    val isMerged: Boolean,
    val namesMatch: Boolean,
)

/** The [TrackBelow] of the part this chapter opens, or null when it opens none. */
fun Chapter.trackBelow(): TrackBelow? =
    partTitle?.let {
        TrackBelow(choice = partOpening, isMerged = mergesIntoItsPart(), namesMatch = hasItsPartsName())
    }

/**
 * What would become of [chapterId] as the track below a part called [partTitle], with [choice] set: for a screen where
 * both are still being edited.
 */
fun List<Chapter>.trackBelowIf(
    chapterId: String,
    partTitle: String,
    choice: PartOpening,
): TrackBelow? =
    firstOrNull { it.id == chapterId }
        ?.run { copy(partTitle = partTitle, partOpening = choice).trackBelow() }

/** The other way round than now, always by hand: the one step the track's own menu has. */
internal fun List<Chapter>.withPartOpeningTurned(chapterId: String): List<Chapter> {
    val chapter = firstOrNull { it.id == chapterId } ?: return this
    return withPartOpening(chapterId, if (chapter.mergesIntoItsPart()) PartOpening.SEPARATE else PartOpening.MERGED)
}
