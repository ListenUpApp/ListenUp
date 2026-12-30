package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.repository.AddableBookMatch
import com.calypsan.listenup.client.domain.repository.AddableBookSearch

/** An [AddableBookSearch] over [books] and their [chapters], by book id: titles first, then chapter names. */
internal class FakeAddableBookSearch(
    private val books: List<BookListItem> = [],
    private val chapters: Map<String, List<Chapter>> = emptyMap(),
) : AddableBookSearch {
    override suspend fun searchBooksToAdd(
        query: String,
        limit: Int,
    ): List<AddableBookMatch> {
        val words = query.trim()
        if (words.isEmpty()) return []
        val byTitle = books.filter { it.title.contains(words, ignoreCase = true) }.take(limit).map { it.id }
        val byChapter =
            books
                .mapNotNull { book ->
                    chapters[book.id.value]
                        ?.firstOrNull { it.title.contains(words, ignoreCase = true) }
                        ?.let { book.id to it.title }
                }.take(limit)
                .toMap()
        return (byTitle + byChapter.keys).distinct().map { AddableBookMatch(it, byChapter[it]) }
    }
}
