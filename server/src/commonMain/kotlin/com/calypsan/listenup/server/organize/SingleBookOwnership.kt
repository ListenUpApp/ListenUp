package com.calypsan.listenup.server.organize

import com.calypsan.listenup.api.dto.scanner.FileType
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.server.audio.audioFilePath
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.io.isUnder
import com.calypsan.listenup.server.io.relativeTo
import com.calypsan.listenup.server.librarywrite.resolvedForContainment
import com.calypsan.listenup.server.scanner.inference.FileTypeRules
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/** How many sizes one query asks about, well below SQLite's limit on bound values. */
private const val SIZES_PER_QUERY = 500

/**
 * [BookOwnership] for one book, at a cost that follows the book and what can overlap it rather than
 * the size of the library: an edit to a title must not look up thousands of books on a network drive.
 *
 * Nothing is read until it is asked for, and nothing outlives the plan it was read for, so an answer is
 * as fresh as a full read would be. Another book can have files among this one's in two ways:
 *
 * - **Its stored path is inside this book's folder**, in this library folder or an overlapping one. The
 *   database answers that for each library folder by the path's beginning, without touching the disk.
 * - **Its stored path runs through a link** that leads here. No path gives that away, but the records
 *   do. A book that recorded an audio file of the exact size of one found here is a suspect, and only
 *   suspects are looked up on disk. When the records cannot vouch for what is here, every book is
 *   looked up after all ([readLibraryOwnership]): when an audio file is not one this book recorded at
 *   that size, or a folder has none of this book's audio in it or beneath it.
 *
 * The answers differ from a full read in one case: a stale row whose path now leads, through a link, to
 * a folder whose every audio file only this book has recorded. A full read leaves the book where it
 * is; here it moves with its own files.
 */
internal class SingleBookOwnership(
    private val sql: ListenUpDatabase,
) : BookOwnership {
    private val library by lazy { sql.readLibraryOwnership() }

    /** Where each live library folder is, resolved, by its id. */
    private val folders: Map<String, LibraryFolder> by lazy {
        sql.libraryFoldersQueries
            .selectLiveFolderRoots()
            .executeAsList()
            .mapNotNull { folder ->
                resolvedForContainment(Path(folder.root_path))?.let {
                    folder.id to LibraryFolder(Path(folder.root_path), it)
                }
            }.toMap()
    }

    override fun filesOf(
        book: BookSyncPayload,
        folderRoot: String,
        arrivedAt: Path?,
    ): List<Path> {
        val location = resolvedForContainment(Path(folderRoot, book.rootRelPath)) ?: return []
        val nested = placesWithin(location) + placesWithin(book.folderId.value, book.rootRelPath)
        // Knowing of more books can only take files away, so when there are none already, that is the answer.
        val files = ownershipOver(nested).filesOf(book, folderRoot, arrivedAt)
        if (files.isEmpty()) return files
        val audioSizes =
            files
                .filter { FileTypeRules.classify(it.name) == FileType.AUDIO }
                .associateWith { SystemFileSystem.metadataOrNull(it)?.size }
        val recordedSizes =
            book.audioFiles.associate { audioFilePath(folderRoot, book.rootRelPath, it.filename) to it.size }
        val isAllRecorded = audioSizes.all { [file, size] -> size != null && recordedSizes[file] == size }
        val isAllBesideAudio =
            files.mapNotNull { it.parent }.distinct().all { folder -> audioSizes.keys.any { it.isUnder(folder) } }
        if (!isAllRecorded || !isAllBesideAudio) {
            return library.filesOf(book, folderRoot, arrivedAt)
        }
        val suspects = placesWithAudioOfSize(audioSizes.values.filterNotNull().distinct(), book.id)
        return if (suspects.isEmpty()) files else ownershipOver(nested + suspects).filesOf(book, folderRoot, arrivedAt)
    }

    /** A path where nothing exists yet can only be another book's by name; one that exists may be reached through a link too. */
    override fun isTakenFrom(
        book: BookSyncPayload,
        path: Path,
    ): Boolean {
        val location = resolvedForContainment(path) ?: return false
        return ownershipOver(placesWithin(location)).isTakenFrom(book, path) ||
            (SystemFileSystem.exists(path) && library.isTakenFrom(book, path))
    }

    private fun ownershipOver(places: List<LibraryOwnership.Place>): BookOwnership =
        LibraryOwnership(places, folders.values.map { it.location }.toSet())

    /** The live books stored at or under [location], by whichever library folders contain it. */
    private fun placesWithin(location: Path): List<LibraryOwnership.Place> =
        folders.entries.flatMap { [id, folder] ->
            val relPath = location.relativeTo(folder.location)
            // Empty is the library folder's own root, which no book owns whatever else is there.
            if (relPath.isNullOrEmpty()) [] else placesWithin(id, relPath)
        }

    private fun placesWithin(
        folderId: String,
        relPath: String,
    ): List<LibraryOwnership.Place> =
        sql.booksQueries
            .selectLivePlacesAtOrBeneath(folder_id = folderId, path = relPath)
            .executeAsList()
            .mapNotNull { placeOf(it.id, it.folder_id, it.root_rel_path) }

    private fun placesWithAudioOfSize(
        sizes: List<Long>,
        otherThan: String,
    ): List<LibraryOwnership.Place> =
        sizes.chunked(SIZES_PER_QUERY).flatMap { chunk ->
            sql.booksQueries
                .selectLivePlacesWithAudioOfSize(sizes = chunk, id = otherThan)
                .executeAsList()
                .mapNotNull { placeOf(it.id, it.folder_id, it.root_rel_path) }
        }

    private fun placeOf(
        bookId: String,
        folderId: String,
        rootRelPath: String,
    ): LibraryOwnership.Place? = folders[folderId]?.let { LibraryOwnership.Place(bookId, Path(it.root, rootRelPath)) }

    /** A library folder's [root] as stored, and the [location] it resolves to. */
    private data class LibraryFolder(
        val root: Path,
        val location: Path,
    )
}
