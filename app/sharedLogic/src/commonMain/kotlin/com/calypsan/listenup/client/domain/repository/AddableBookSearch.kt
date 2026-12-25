@file:MustUseReturnValues

package com.calypsan.listenup.client.domain.repository

import com.calypsan.listenup.core.BookId

/** Finds books in the whole library to put in a reading order, also by the names of the stories in them. */
internal interface AddableBookSearch {
    /**
     * The books this device has that match [query], without those held for review: the best matches of the book search
     * first, then those that only have a chapter with [query] in its name. Chapter names count from
     * [MIN_CHAPTER_QUERY_LENGTH] characters on. A blank query finds nothing.
     *
     * @param limit the most books to return of each of the two kinds.
     */
    suspend fun searchBooksToAdd(
        query: String,
        limit: Int,
    ): List<AddableBookMatch>

    companion object {
        /** The shortest query that is looked for in chapter names: a shorter one is in nearly every book. */
        const val MIN_CHAPTER_QUERY_LENGTH = 3
    }
}

/** A book found for a reading order. [chapterTitle] is its first chapter with the query in its name, if any has it. */
internal data class AddableBookMatch(
    val bookId: BookId,
    val chapterTitle: String? = null,
)
