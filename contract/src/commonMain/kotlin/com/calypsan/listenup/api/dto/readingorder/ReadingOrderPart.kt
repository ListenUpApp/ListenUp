package com.calypsan.listenup.api.dto.readingorder

import com.calypsan.listenup.core.BookId
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One run of whole chapters of one book, as an entry in a reading order (#1728): a story from a collection, say.
 *
 * It names its chapters as the sender saw them, so a server whose copy of the book has changed since refuses the part
 * instead of storing other chapters than the ones chosen. Where the last chapter ends, the server works out itself.
 *
 * @property bookId the book. A part never moves to another one.
 * @property name what the part is called; the rule is
 *   [com.calypsan.listenup.domain.readingorder.ReadingOrderPartName].
 * @property first the chapter it starts with.
 * @property last the chapter it ends with; the same as [first] for a part of one chapter.
 */
@Serializable
@SerialName("ReadingOrderPart")
data class ReadingOrderPart(
    @SerialName("bookId") val bookId: BookId,
    @SerialName("name") val name: String,
    @SerialName("first") val first: ReadingOrderPartChapter,
    @SerialName("last") val last: ReadingOrderPartChapter,
)

/**
 * The first or the last chapter of a [ReadingOrderPart]. Its name and start are kept beside its number because a rescan
 * can renumber, rename or move chapters, and chapter ids don't survive one.
 *
 * @property number its place in the book, from 1.
 * @property title its name in the book.
 * @property startMs where it starts, in the time of the whole book.
 */
@Serializable
@SerialName("ReadingOrderPartChapter")
data class ReadingOrderPartChapter(
    @SerialName("number") val number: Int,
    @SerialName("title") val title: String,
    @SerialName("startMs") val startMs: Long,
)
