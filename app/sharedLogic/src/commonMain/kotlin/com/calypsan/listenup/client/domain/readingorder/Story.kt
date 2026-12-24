package com.calypsan.listenup.client.domain.readingorder

/**
 * One story of a collection.
 *
 * @property firstChapter its first chapter's place in the book, counted from 1.
 * @property lastChapter its last chapter's place.
 */
internal data class Story(
    val name: String,
    val firstChapter: Int,
    val lastChapter: Int,
    val durationMs: Long,
)
