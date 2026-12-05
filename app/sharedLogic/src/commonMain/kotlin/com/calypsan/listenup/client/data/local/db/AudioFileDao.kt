package com.calypsan.listenup.client.data.local.db

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert

/**
 * DAO for [AudioFileEntity] — per-book audio files used by playback and downloads.
 *
 * Queries always return rows ordered by `index` ASC so callers don't have to sort.
 * The backtick-quoted `` `index` `` in raw SQL is defensive — `INDEX` is used as a
 * DDL keyword in SQLite in some contexts, so escaping the column reference avoids
 * any parser ambiguity.
 *
 * Sync / firehose / playback-fallback writers all use the delete-then-upsert pattern
 * inside their existing `transactionRunner.atomically { }` blocks. The DAO does
 * not own transactions itself.
 */
@Dao
internal interface AudioFileDao {
    @Query("SELECT * FROM audio_files WHERE bookId = :bookId ORDER BY `index` ASC")
    suspend fun getForBook(bookId: String): List<AudioFileEntity>

    /** The ids of the books that own any of [audioFileIds]. */
    @Query("SELECT DISTINCT bookId FROM audio_files WHERE id IN (:audioFileIds)")
    suspend fun getBookIdsOwning(audioFileIds: List<String>): List<String>

    @Upsert
    suspend fun upsertAll(entities: List<AudioFileEntity>)

    @Query("DELETE FROM audio_files WHERE bookId = :bookId")
    suspend fun deleteForBook(bookId: String)

    /** Delete every audio file row. Used by the sign-out / server-switch library reset. */
    @Query("DELETE FROM audio_files")
    suspend fun deleteAll()
}
