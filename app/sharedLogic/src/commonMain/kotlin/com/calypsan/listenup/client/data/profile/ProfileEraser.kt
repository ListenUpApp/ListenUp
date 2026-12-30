package com.calypsan.listenup.client.data.profile

import com.calypsan.listenup.core.IODispatcher
import com.calypsan.listenup.core.SecureStorage
import kotlinx.coroutines.withContext
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/** What the original home keeps in the device's own folder, beside things that belong to everyone, such as the log. */
private val ORIGINAL_FOLDERS = ["audiobooks", "covers", "contributors", "avatars", "documents", FACE_FOLDER]

/** What SQLite writes beside a database. */
private val DATABASE_FILES = ["", "-wal", "-shm", "-journal", ".lck"]

/** Takes everything a closed profile kept off this device: its files, its database and its keys. */
internal class ProfileEraser(
    private val deviceDir: Path,
    private val storage: SecureStorage,
    private val originalDatabase: Path,
) {
    suspend fun erase(home: ProfileHome) {
        // The sign-in goes first: whatever a failure leaves behind, nobody is signed in to it.
        val keys = ProfileSecureStorage(storage, home)
        StoredKey.entries.filter { it.owner == KeyOwner.PROFILE }.forEach { keys.delete(it.key) }
        withContext(IODispatcher) {
            when (home) {
                ProfileHome.Original -> {
                    ORIGINAL_FOLDERS.forEach { deleteTree(Path(deviceDir, it)) }
                    DATABASE_FILES.forEach { SystemFileSystem.delete(Path("$originalDatabase$it"), mustExist = false) }
                }

                is ProfileHome.Own -> {
                    deleteTree(profileFolder(deviceDir, home))
                }
            }
        }
    }
}

private fun deleteTree(path: Path) {
    if (SystemFileSystem.metadataOrNull(path)?.isDirectory == true) SystemFileSystem.list(path).forEach(::deleteTree)
    SystemFileSystem.delete(path, mustExist = false)
}
