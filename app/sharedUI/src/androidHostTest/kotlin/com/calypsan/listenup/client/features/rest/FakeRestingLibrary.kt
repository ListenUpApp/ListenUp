package com.calypsan.listenup.client.features.rest

/** Has [wall] behind every book, and remembers which covers it was asked to fetch. */
internal class FakeRestingLibrary(
    private val wall: List<RestingCover> = [],
    private val fileOf: (bookId: String) -> String? = { null },
) : RestingLibrary {
    val fetched = mutableListOf<String>()

    override suspend fun drawWall(playingBookId: String): List<RestingCover> = wall

    override suspend fun fetchCover(bookId: String): String? {
        fetched += bookId
        return fileOf(bookId)
    }
}
