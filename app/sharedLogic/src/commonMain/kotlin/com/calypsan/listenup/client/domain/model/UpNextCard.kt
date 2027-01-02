package com.calypsan.listenup.client.domain.model

/**
 * One Up next card on Home: the next entry of a reading order the reader follows, "Up next · 8 of 12".
 *
 * @property seriesId the series page to open for the order.
 * @property narratorNames the narrators joined with ", ", or null when the book names none.
 * @property narratedByAi whether an AI voice reads it; the book then names no narrator.
 * @property isDownloaded every file is on this device, so it plays with no server.
 * @property part the part of the book that is next, or null for the whole book.
 * @property inProgress how far through [part] the reader is, or null when they haven't begun it.
 */
data class UpNextCard(
    val orderId: String,
    val orderName: String,
    val number: Int,
    val total: Int,
    val seriesId: String,
    val bookId: String,
    val title: String,
    val authorNames: String,
    val narratorNames: String?,
    val narratedByAi: Boolean = false,
    val coverPath: String?,
    val coverHash: String?,
    val isDownloaded: Boolean,
    val part: BookPart? = null,
    val inProgress: BookPartInProgress? = null,
)
