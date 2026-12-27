package com.calypsan.listenup.client.playback

/**
 * Current chapter information for notification and UI, derived by [chapterInfoAt] from a [ChapterWindow].
 *
 * @property index the chapter's place in the whole book: what everything that acts on a chapter goes by.
 * @property number the number to show for it, or null when it is shown as its part's header.
 * @property totalChapters how many chapters have a number in the book this one is in, for "Chapter 3 of 11".
 */
data class ChapterInfo(
    val index: Int,
    val number: Int?,
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val remainingMs: Long,
    val totalChapters: Int,
    val isGenericTitle: Boolean,
)
