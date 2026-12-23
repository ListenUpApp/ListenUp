package com.calypsan.listenup.server.librarywrite

import com.calypsan.listenup.server.io.deleteRecursively
import com.calypsan.listenup.server.io.fileIoDispatcher
import com.calypsan.listenup.server.io.readBytes
import com.calypsan.listenup.server.io.readText
import com.calypsan.listenup.server.io.writeBytes
import com.calypsan.listenup.server.logging.loggerFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.writeString
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val logger = loggerFor<WriteJournal>()

/**
 * How the operation ids of organize moves began before a move was limited to the files its book owns.
 *
 * Such an entry may list another book's files, or the whole library, and nothing in it says so. It can
 * never be told apart from a safe one, so none is ever carried out again: whatever starts with this is
 * discarded, and new organize moves must not reuse it.
 */
private const val RETIRED_ORGANIZE_OP_ID_PREFIX = "organize-move-"

/**
 * Crash-resumable journal for in-flight [WriteManifest]s, filesystem-truth like
 * [com.calypsan.listenup.server.absimport.ImportPaths] / `ImportStore` — no database table.
 *
 * One `<opId>.json` file per manifest under [journalDir] holds the ops plus a per-op `done` flag,
 * index-aligned with the manifest's op list. [WriteOp.WriteFile] payloads are staged to a sibling
 * `<opId>.data/<index>` file rather than inlined in the JSON — write bytes are typically
 * image/document-sized and don't belong in a struct rewritten on every op completion. Both the
 * `<opId>.json` file and its `.data/` sibling are removed once every op reports done ([delete]).
 *
 * [LibraryWriteBroker] is the only caller: [persist] before executing a manifest's first op,
 * [markOpDone] after each op lands, [delete] once the whole manifest completes, and, for
 * [LibraryWriteBroker.recoverJournal] at boot, [discardRetired] followed by [listPending] to
 * reconstruct interrupted manifests.
 */
class WriteJournal(
    private val journalDir: Path,
) {
    /** Persists [manifest] with every op undone, staging each [WriteOp.WriteFile]'s bytes to a data file. */
    suspend fun persist(manifest: WriteManifest): Unit =
        onIo {
            SystemFileSystem.createDirectories(journalDir)
            var dataIndex = 0
            val persistedOps =
                manifest.ops.map { op ->
                    when (op) {
                        is WriteOp.EnsureDir -> {
                            PersistedOp.PersistedEnsureDir(dir = op.dir.toString())
                        }

                        is WriteOp.MoveFile -> {
                            PersistedOp.PersistedMoveFile(from = op.from.toString(), to = op.to.toString())
                        }

                        is WriteOp.ImportFile -> {
                            PersistedOp.PersistedImportFile(
                                from = op.from.toString(),
                                to = op.to.toString(),
                                fromRoot = op.fromRoot.toString(),
                            )
                        }

                        is WriteOp.WriteFile -> {
                            val index = dataIndex++
                            SystemFileSystem.createDirectories(dataDirFor(manifest.opId))
                            dataFileFor(manifest.opId, index).writeBytes(op.bytes)
                            PersistedOp.PersistedWriteFile(target = op.target.toString(), dataIndex = index)
                        }

                        is WriteOp.DeleteFile -> {
                            PersistedOp.PersistedDeleteFile(target = op.target.toString())
                        }

                        is WriteOp.DeleteDirIfEmpty -> {
                            PersistedOp.PersistedDeleteDirIfEmpty(dir = op.dir.toString())
                        }

                        is WriteOp.DeleteDir -> {
                            PersistedOp.PersistedDeleteDir(dir = op.dir.toString())
                        }
                    }
                }
            jsonFor(manifest.opId).writeJournalAtomically(
                json.encodeToString(PersistedManifest(manifest.opId, persistedOps)),
            )
        }

    /** Marks op [index] of manifest [opId] as done, so a later [listPending] skips re-applying it. */
    suspend fun markOpDone(
        opId: String,
        index: Int,
    ): Unit =
        onIo {
            val file = jsonFor(opId)
            val current = json.decodeFromString<PersistedManifest>(file.readText())
            val updated = current.copy(ops = current.ops.mapIndexed { i, op -> if (i == index) op.markDone() else op })
            file.writeJournalAtomically(json.encodeToString(updated))
        }

    /** Removes the journal entry and any staged data for [opId] — call once every op has completed. */
    suspend fun delete(opId: String): Unit =
        onIo {
            SystemFileSystem.delete(jsonFor(opId), mustExist = false)
            deleteRecursively(dataDirFor(opId))
        }

    /**
     * Drops, unread, every organize move an earlier version left unfinished, so that none can run.
     * Nothing is lost with it: the organizer plans the book again from where it is now.
     */
    suspend fun discardRetired(): Unit =
        onIo {
            if (!SystemFileSystem.exists(journalDir)) return@onIo
            val retired = SystemFileSystem.list(journalDir).filter { it.name.startsWith(RETIRED_ORGANIZE_OP_ID_PREFIX) }
            for (entry in retired) {
                logger.info { "discarding an organize move left by an earlier version: ${entry.name}" }
                deleteRecursively(entry)
            }
        }

    /**
     * Every manifest still in the journal, with staged [WriteOp.WriteFile] bytes reattached, and
     * its per-op done flags. Per-file isolation: a journal file that fails to read or deserialize
     * (corrupt, truncated, missing staged data) is logged, **left on disk for inspection**, and
     * skipped — one bad file must never abort recovery of every other pending manifest, since
     * [LibraryWriteBroker.recoverJournal] sits on the boot path.
     */
    suspend fun listPending(): List<PendingManifest> =
        onIo {
            if (!SystemFileSystem.exists(journalDir)) return@onIo []
            SystemFileSystem
                .list(journalDir)
                .filter { it.name.endsWith(".json") }
                .mapNotNull { file -> readPendingOrNull(file) }
        }

    /** Reads one journal file into a [PendingManifest], or null (with a warning) if it's unreadable. */
    private fun readPendingOrNull(file: Path): PendingManifest? =
        try {
            val persisted = json.decodeFromString<PersistedManifest>(file.readText())
            PendingManifest(
                manifest =
                    WriteManifest(
                        opId = persisted.opId,
                        ops = persisted.ops.map { it.toWriteOp(persisted.opId) },
                    ),
                doneFlags = persisted.ops.map { it.done },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "skipping unreadable write-journal file $file — left on disk for inspection" }
            null
        }

    private fun jsonFor(opId: String) = Path(journalDir, "$opId.json")

    private fun dataDirFor(opId: String) = Path(journalDir, "$opId.data")

    private fun dataFileFor(
        opId: String,
        index: Int,
    ) = Path(dataDirFor(opId), index.toString())

    private fun PersistedOp.toWriteOp(opId: String): WriteOp =
        when (this) {
            is PersistedOp.PersistedEnsureDir -> {
                WriteOp.EnsureDir(Path(dir))
            }

            is PersistedOp.PersistedMoveFile -> {
                WriteOp.MoveFile(Path(from), Path(to))
            }

            is PersistedOp.PersistedImportFile -> {
                WriteOp.ImportFile(Path(from), Path(to), Path(fromRoot))
            }

            is PersistedOp.PersistedWriteFile -> {
                WriteOp.WriteFile(
                    Path(target),
                    dataFileFor(opId, dataIndex).readBytes(),
                )
            }

            is PersistedOp.PersistedDeleteFile -> {
                WriteOp.DeleteFile(Path(target))
            }

            is PersistedOp.PersistedDeleteDirIfEmpty -> {
                WriteOp.DeleteDirIfEmpty(Path(dir))
            }

            is PersistedOp.PersistedDeleteDir -> {
                WriteOp.DeleteDir(Path(dir))
            }
        }

    private suspend fun <T> onIo(block: () -> T): T = withContext(fileIoDispatcher) { block() }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}

/** A manifest reconstructed from the journal, paired with which of its ops are already done. */
data class PendingManifest(
    val manifest: WriteManifest,
    val doneFlags: List<Boolean>,
)

/** Server-internal persisted shape of a [WriteManifest] (`<opId>.json`). */
@Serializable
private data class PersistedManifest(
    @SerialName("opId")
    val opId: String,
    @SerialName("ops")
    val ops: List<PersistedOp>,
)

/** Server-internal persisted shape of a single [WriteOp], plus its completion flag. */
@Serializable
private sealed interface PersistedOp {
    /** Whether this op already completed — a resumed manifest never re-applies a done op. */
    val done: Boolean

    /** Persisted [WriteOp.EnsureDir]: the directory to create. Naturally idempotent to re-apply. */
    @Serializable
    @SerialName("PersistedOp.EnsureDir")
    data class PersistedEnsureDir(
        @SerialName("dir")
        val dir: String,
        @SerialName("done")
        override val done: Boolean = false,
    ) : PersistedOp

    /** Persisted [WriteOp.MoveFile]: source and destination paths. Idempotency rule on [WriteOp.MoveFile]. */
    @Serializable
    @SerialName("PersistedOp.MoveFile")
    data class PersistedMoveFile(
        @SerialName("from")
        val from: String,
        @SerialName("to")
        val to: String,
        @SerialName("done")
        override val done: Boolean = false,
    ) : PersistedOp

    /**
     * Persisted [WriteOp.ImportFile]: source, destination, and the staging root the source must
     * resolve inside. [fromRoot] is persisted rather than re-derived so a crash-resume asks the
     * broker exactly the containment question the first attempt asked.
     */
    @Serializable
    @SerialName("PersistedOp.ImportFile")
    data class PersistedImportFile(
        @SerialName("from")
        val from: String,
        @SerialName("to")
        val to: String,
        @SerialName("fromRoot")
        val fromRoot: String,
        @SerialName("done")
        override val done: Boolean = false,
    ) : PersistedOp

    /** Persisted [WriteOp.WriteFile]: target path plus the index of its staged bytes under `<opId>.data/`. */
    @Serializable
    @SerialName("PersistedOp.WriteFile")
    data class PersistedWriteFile(
        @SerialName("target")
        val target: String,
        @SerialName("dataIndex")
        val dataIndex: Int,
        @SerialName("done")
        override val done: Boolean = false,
    ) : PersistedOp

    /** Persisted [WriteOp.DeleteFile]: the path to delete. A missing target counts as already done. */
    @Serializable
    @SerialName("PersistedOp.DeleteFile")
    data class PersistedDeleteFile(
        @SerialName("target")
        val target: String,
        @SerialName("done")
        override val done: Boolean = false,
    ) : PersistedOp

    /** Persisted [WriteOp.DeleteDirIfEmpty]: the directory to delete if empty. Idempotency rule on [WriteOp.DeleteDirIfEmpty]. */
    @Serializable
    @SerialName("PersistedOp.DeleteDirIfEmpty")
    data class PersistedDeleteDirIfEmpty(
        @SerialName("dir")
        val dir: String,
        @SerialName("done")
        override val done: Boolean = false,
    ) : PersistedOp

    /**
     * Persisted [WriteOp.DeleteDir]: the directory to delete recursively. Only the path is
     * recorded — the refusals that gate the op are re-asked from live library state on replay, so
     * a folder that stopped being a library root (or started being one) between the crash and the
     * resume is judged as it is *now*, not as it was.
     */
    @Serializable
    @SerialName("PersistedOp.DeleteDir")
    data class PersistedDeleteDir(
        @SerialName("dir")
        val dir: String,
        @SerialName("done")
        override val done: Boolean = false,
    ) : PersistedOp
}

private fun PersistedOp.markDone(): PersistedOp =
    when (this) {
        is PersistedOp.PersistedEnsureDir -> copy(done = true)
        is PersistedOp.PersistedMoveFile -> copy(done = true)
        is PersistedOp.PersistedImportFile -> copy(done = true)
        is PersistedOp.PersistedWriteFile -> copy(done = true)
        is PersistedOp.PersistedDeleteFile -> copy(done = true)
        is PersistedOp.PersistedDeleteDirIfEmpty -> copy(done = true)
        is PersistedOp.PersistedDeleteDir -> copy(done = true)
    }

/**
 * Writes journal JSON via a temp file and an atomic rename.
 *
 * A bare truncate-and-write is the one thing the journal must not do: `markOpDone` runs
 * immediately after **every destructive op**, so a crash during that rewrite truncates the very
 * file that records what has already happened. `listPending` then skips the manifest as
 * unreadable and the half-applied change is never resumed — precisely the "half-changed forever"
 * outcome the journal exists to prevent, reachable through the journal's own writer.
 */
private fun Path.writeJournalAtomically(text: String) {
    val tmp = Path(parent ?: this, ".$name.tmp")
    SystemFileSystem.sink(tmp).buffered().use { it.writeString(text) }
    SystemFileSystem.atomicMove(tmp, this)
}
