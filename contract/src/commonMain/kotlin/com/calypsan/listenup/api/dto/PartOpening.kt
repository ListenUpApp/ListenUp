package com.calypsan.listenup.api.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * How a chapter that opens a part is shown: as the part's header, or as a chapter of its own under it. A choice made
 * by hand wins over the names of the two.
 */
@Serializable
@SerialName("PartOpening")
enum class PartOpening {
    /** Nobody chose. The chapter is the header when it has the part's name. */
    AUTOMATIC,

    /** Chosen by hand: the chapter is the header, whatever it is called. */
    MERGED,

    /** Chosen by hand: the chapter keeps its own row, whatever it is called. */
    SEPARATE,
}

/**
 * The [PartOpening] this chapter has once an edit is saved over [stored], the chapters the book has now.
 *
 * An edit sends every chapter of the book, so one that says nothing about the choice (null) must not undo it: an older
 * app doesn't know of it, and a device that was offline may not have heard of it yet. Without a part to open there is
 * nothing to choose.
 */
fun ChapterInput.partOpeningOver(stored: Map<String, PartOpening>): PartOpening =
    if (partTitle == null) PartOpening.AUTOMATIC else partOpening ?: stored[id] ?: PartOpening.AUTOMATIC

/** The [PartOpening] stored under [name], or null when it is none this version knows. */
fun partOpeningNamed(name: String?): PartOpening? =
    PartOpening.entries.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) }
