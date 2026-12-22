package com.calypsan.listenup.client.domain.model

/**
 * One Up next card on Home: the next book in a reading order the reader follows, "Up next · 8 of 12".
 *
 * @property seriesId the series page to open for the order.
 * @property narratorNames the narrators joined with ", ", or null when the book names none.
 * @property isDownloaded every file is on this device, so it plays with no server.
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
    val coverPath: String?,
    val coverHash: String?,
    val isDownloaded: Boolean,
)
