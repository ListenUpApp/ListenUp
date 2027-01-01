@file:MustUseReturnValues

package com.calypsan.listenup.client.domain.repository

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.valueOrNull
import com.calypsan.listenup.core.BookId
import io.github.oshai.kotlinlogging.KotlinLogging

private val libraryWallLogger = KotlinLogging.logger {}

/** Draws the covers that pass behind the playing book on a television nobody has touched for a while. */
interface LibraryWallRepository {
    /**
     * Other books of the open library for a wall of [LIBRARY_WALL_ROWS] rows of [LIBRARY_WALL_COLUMNS], row by row, or
     * none when there are too few of them to fill it. A new draw each time.
     *
     * Every second row stands half a place further along, and the wall goes on where it ends: no book is next to itself,
     * nor beside its own series while others are left. Never [playing], nor a book held for review.
     */
    suspend fun draw(playing: BookId): AppResult<List<WallBook>>
}

/** [LibraryWallRepository.draw], or no wall when the library can't be read. */
suspend fun LibraryWallRepository.drawOrEmpty(playing: BookId): List<WallBook> =
    draw(playing)
        .valueOrNull { libraryWallLogger.warn { "drawOrEmpty: ${it.debugInfo ?: it.message}" } }
        .orEmpty()

/** How many covers stand in a row of the wall. */
const val LIBRARY_WALL_COLUMNS: Int = 6

/** How many rows the wall has before it repeats. */
const val LIBRARY_WALL_ROWS: Int = 4

/** A book on the wall: what its cover, or the one drawn for a book without, needs. */
data class WallBook(
    val id: String,
    val title: String,
    val authorName: String?,
    val coverPath: String?,
    val coverHash: String?,
)
