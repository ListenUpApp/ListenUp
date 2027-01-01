package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.core.suspendRunCatching
import com.calypsan.listenup.client.data.local.db.BookDao
import com.calypsan.listenup.client.data.local.db.WallBookRow
import com.calypsan.listenup.client.data.local.db.coverPathFor
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.LIBRARY_WALL_COLUMNS
import com.calypsan.listenup.client.domain.repository.LIBRARY_WALL_ROWS
import com.calypsan.listenup.client.domain.repository.LibraryWallRepository
import com.calypsan.listenup.client.domain.repository.WallBook
import com.calypsan.listenup.core.BookId

/** More than the wall has places for, so that those of one series can be passed over. */
private const val DRAWN = 96

/** With fewer, the same few covers would fill the screen. */
private const val FEWEST = 12

/** Room-backed [LibraryWallRepository]. Prefers books whose covers are on the device, so a wall rarely needs the network. */
internal class LibraryWallRepositoryImpl(
    private val bookDao: BookDao,
    private val imageStorage: ImageStorage,
) : LibraryWallRepository {
    override suspend fun draw(playing: BookId): AppResult<List<WallBook>> =
        suspendRunCatching {
            val drawn = bookDao.drawForWall(playing = playing, limit = DRAWN)
            if (drawn.size < FEWEST) return@suspendRunCatching []
            wallOrder(drawn.map { it.seriesId?.value }).map { drawn[it].toWallBook() }
        }

    private fun WallBookRow.toWallBook() =
        WallBook(
            id = id.value,
            title = title,
            authorName = authorName,
            coverPath = imageStorage.coverPathFor(id, coverDownloadedAt),
            coverHash = coverHash,
        )
}

/**
 * Which book stands at each place of the wall, row by row, as indices into [seriesOfBooks]. The earlier books come
 * first; none repeats before all have been used, none is next to itself, and none beside its own series where another
 * would do. Needs seven books: a place has six neighbours.
 */
internal fun wallOrder(seriesOfBooks: List<String?>): List<Int> {
    val uses = IntArray(seriesOfBooks.size)
    val wall = mutableListOf<Int>()
    repeat(LIBRARY_WALL_ROWS * LIBRARY_WALL_COLUMNS) { place ->
        val beside = neighbours(place).mapNotNull(wall::getOrNull)
        val seriesBeside = beside.mapNotNull { seriesOfBooks[it] }
        val book =
            seriesOfBooks.indices
                .filter { it !in beside }
                .minWith(compareBy({ uses[it] }, { seriesOfBooks[it] in seriesBeside }))
        uses[book]++
        wall += book
    }
    return wall
}

/** The places that touch [place]. The last row and column touch the first ones, as the wall repeats. */
internal fun neighbours(place: Int): Set<Int> {
    val row = place / LIBRARY_WALL_COLUMNS
    val column = place % LIBRARY_WALL_COLUMNS
    // Every second row stands half a place further along.
    val slanted = if (row % 2 == 0) [column - 1, column] else [column, column + 1]
    return buildSet {
        add(placeAt(row, column - 1))
        add(placeAt(row, column + 1))
        for (across in slanted) {
            add(placeAt(row - 1, across))
            add(placeAt(row + 1, across))
        }
    }
}

private fun placeAt(
    row: Int,
    column: Int,
): Int = row.mod(LIBRARY_WALL_ROWS) * LIBRARY_WALL_COLUMNS + column.mod(LIBRARY_WALL_COLUMNS)
