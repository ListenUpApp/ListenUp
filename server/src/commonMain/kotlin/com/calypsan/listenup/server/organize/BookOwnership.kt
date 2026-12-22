package com.calypsan.listenup.server.organize

import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.io.isSymlink
import com.calypsan.listenup.server.librarywrite.FinalLink
import com.calypsan.listenup.server.librarywrite.resolvedForContainment
import com.calypsan.listenup.server.services.liveBookPlaces
import com.calypsan.listenup.server.services.readLiveBookPlaces
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/**
 * Which files on disk are a book's own, and so the only ones an organize move may take.
 *
 * **The rule.** A book owns the files under its folder, except those at or under another live book's
 * path and those at or under a library folder's root. A book that is one file loose in the library
 * root owns that file and nothing beside it. It follows that a book stored at a library root owns
 * nothing: its folder is the whole library.
 *
 * Paths are compared resolved and whole, segment by segment, over every library folder on the server
 * (see [liveBookPlaces]), so `Dune` does not contain `Dune Messiah`, and a book in an overlapping
 * library folder is seen. A folder reached through a link is nobody's: the scanner does not
 * descend one either, and what it leads to may be another book.
 *
 * [LibraryOwnership] answers from one read of every book, for planning a whole library.
 * [SingleBookOwnership] gives the same answers for one book without that read.
 */
internal interface BookOwnership {
    /**
     * The files of [book], which is stored in the library folder at [folderRoot], leaving out
     * [arrivedAt]: where the book is moving to can lie inside its present folder, and what is there
     * has already arrived.
     */
    fun filesOf(
        book: BookSyncPayload,
        folderRoot: String,
        arrivedAt: Path? = null,
    ): List<Path>

    /**
     * True when [path] is the path of a live book other than [book], or the root of a library folder.
     * One that cannot be resolved is nobody's, and the broker refuses to write there.
     */
    fun isTakenFrom(
        book: BookSyncPayload,
        path: Path,
    ): Boolean
}

/**
 * [BookOwnership] as far as the given places go. Resolving them once and then looking paths up is what
 * keeps planning a whole library linear in its size.
 */
internal class LibraryOwnership(
    places: List<Place>,
    private val libraryRoots: Set<Path>,
) : BookOwnership {
    /** The [path] a live book is stored at. */
    data class Place(
        val bookId: String,
        val path: Path,
    )

    private val bookIdsByPath: Map<Path, Set<String>> =
        buildMap<Path, MutableSet<String>> {
            for (place in places) {
                // A book that is itself a link is both where the link sits and where it leads.
                val locations = FinalLink.entries.mapNotNull { resolvedForContainment(place.path, it) }
                for (location in locations) getOrPut(location) { mutableSetOf() } += place.bookId
            }
        }

    override fun filesOf(
        book: BookSyncPayload,
        folderRoot: String,
        arrivedAt: Path?,
    ): List<Path> {
        val bookPath = Path(folderRoot, book.rootRelPath)
        val isLooseFile = SystemFileSystem.metadataOrNull(bookPath)?.isRegularFile == true
        val location =
            resolvedForContainment(bookPath, if (isLooseFile) FinalLink.InPlace else FinalLink.Follow) ?: return []
        if (isLooseFile) return if (isHeldByAnother(book.id, location)) [] else [bookPath]
        return filesUnder(
            dir = bookPath,
            location = location,
            bookId = book.id,
            excluded = arrivedAt?.let { resolvedForContainment(it) },
        )
    }

    override fun isTakenFrom(
        book: BookSyncPayload,
        path: Path,
    ): Boolean = resolvedForContainment(path)?.let { isHeldByAnother(book.id, it) } == true

    /** Walks [dir], which resolves to [location]. No link is followed on the way down, so a child's location is its name under it. */
    private fun filesUnder(
        dir: Path,
        location: Path,
        bookId: String,
        excluded: Path?,
    ): List<Path> {
        if (location == excluded || isHeldByAnother(bookId, location)) return []
        if (SystemFileSystem.metadataOrNull(dir)?.isDirectory != true) return []
        return SystemFileSystem.list(dir).sortedBy { it.name }.flatMap { child ->
            val childLocation = Path(location, child.name)
            val metadata = SystemFileSystem.metadataOrNull(child)
            when {
                metadata == null -> {
                    []
                }

                metadata.isDirectory && isSymlink(child) -> {
                    []
                }

                metadata.isDirectory -> {
                    filesUnder(
                        dir = child,
                        location = childLocation,
                        bookId = bookId,
                        excluded = excluded,
                    )
                }

                isHeldByAnother(bookId, childLocation) -> {
                    []
                }

                else -> {
                    [child]
                }
            }
        }
    }

    private fun isHeldByAnother(
        bookId: String,
        location: Path,
    ): Boolean = location in libraryRoots || bookIdsByPath[location].orEmpty().any { it != bookId }
}

/**
 * Ownership over every live book and library folder on the server, as they are now. It looks each one
 * up on disk, so call it outside a transaction: a slow drive would hold the database up meanwhile.
 */
internal fun ListenUpDatabase.readLibraryOwnership(): LibraryOwnership =
    LibraryOwnership(
        places = transactionWithResult { readLiveBookPlaces() }.map { LibraryOwnership.Place(it.bookId, it.path) },
        libraryRoots =
            libraryFoldersQueries
                .selectLiveRootPaths()
                .executeAsList()
                .mapNotNull { resolvedForContainment(Path(it)) }
                .toSet(),
    )
