package com.calypsan.listenup.client.domain.model

/**
 * The part of a book that a card on Home stands for, instead of the whole book: an entry of its own in a reading order.
 *
 * @property entryId the entry in the reading order.
 */
data class BookPart(
    val entryId: String,
    val name: String,
)

/**
 * A [part] in Continue Listening, and how far through it the reader is.
 *
 * @property percent the percent to print, of the part and not of the book.
 */
data class BookPartInProgress(
    val part: BookPart,
    val percent: Int,
    val remainingMs: Long,
) {
    /** [percent] as a bar draws it, `0..1`. */
    internal val fraction: Float get() = percent / WHOLE

    private companion object {
        const val WHOLE = 100f
    }
}
