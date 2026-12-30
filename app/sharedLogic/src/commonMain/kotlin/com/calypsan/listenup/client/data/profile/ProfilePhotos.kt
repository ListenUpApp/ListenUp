package com.calypsan.listenup.client.data.profile

import com.calypsan.listenup.api.dto.image.ImageFrame
import com.calypsan.listenup.client.core.image.photoVersionOf
import com.calypsan.listenup.core.IODispatcher
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

private val logger = KotlinLogging.logger {}

/** The folder in a profile's home for its copy. The original home's is erased by name, see [ProfileEraser]. */
internal const val FACE_FOLDER = "face"

/** Someone's own photo, as their open library has it. */
internal sealed interface LibraryPhoto {
    /** They show their initials. */
    data object None : LibraryPhoto

    /** They may have one, but it isn't on this device now. */
    data object NotHere : LibraryPhoto

    /** It is in [file], and sits in its circle as [frame] says; null is the centre crop. */
    data class Here(
        val file: Path,
        val frame: ImageFrame?,
    ) : LibraryPhoto
}

/**
 * A copy of each listed person's photo, to draw while their library is closed.
 *
 * It lives in the person's own home, so it goes when they do. A copy is named after its content: a new photo is a new
 * file, which nothing that remembers drawn pictures mistakes for the one before it, or for anyone else's. On Apple TV
 * the system may empty that folder, and then the initials show until the library has been open again.
 */
internal class ProfilePhotos(
    private val deviceDir: Path,
    private val registry: ProfileRegistry,
    /** Keeps a folder the server can fill again out of backups, on platforms that need telling. Called before a write. */
    private val markServerRecoverable: (Path) -> Unit = {},
) {
    /** Brings [home]'s copy up to date with [photo]. A copy that can't be made leaves the one before it. */
    suspend fun keep(
        home: ProfileHome,
        photo: LibraryPhoto,
    ) {
        try {
            when (photo) {
                LibraryPhoto.NotHere -> {
                    return
                }

                LibraryPhoto.None -> {
                    registry.keepPhoto(home, null)
                    deleteAllBut(home, null)
                }

                is LibraryPhoto.Here -> {
                    val version = copy(home, photo.file)
                    registry.keepPhoto(home, KeptPhoto(version, photo.frame))
                    // Last: whatever the list names is always there.
                    deleteAllBut(home, version)
                }
            }
        } catch (e: IOException) {
            logger.warn(e) { "Couldn't keep a photo for the profile list" }
        }
    }

    /** Where [profile]'s copy is, or null when there is none to draw. */
    fun fileOf(profile: ListedProfile): Path? {
        val photo = profile.photo ?: return null
        return fileOf(profile.home, photo.version).takeIf { file ->
            SystemFileSystem.metadataOrNull(file)?.isRegularFile == true
        }
    }

    private suspend fun copy(
        home: ProfileHome,
        from: Path,
    ): String =
        withContext(IODispatcher) {
            val bytes = SystemFileSystem.source(from).buffered().use { it.readByteArray() }
            val version = photoVersionOf(bytes)
            val file = fileOf(home, version)
            if (!SystemFileSystem.exists(file)) {
                val folder = folderOf(home)
                SystemFileSystem.createDirectories(folder)
                markServerRecoverable(folder)
                val next = Path("$file.next")
                SystemFileSystem.sink(next).buffered().use { it.write(bytes) }
                SystemFileSystem.atomicMove(next, file)
            }
            version
        }

    private suspend fun deleteAllBut(
        home: ProfileHome,
        version: String?,
    ) = withContext(IODispatcher) {
        val folder = folderOf(home)
        if (SystemFileSystem.exists(folder)) {
            val kept = version?.let { fileOf(home, it).name }
            SystemFileSystem.list(folder).filter { it.name != kept }.forEach { SystemFileSystem.delete(it) }
        }
    }

    private fun fileOf(
        home: ProfileHome,
        version: String,
    ) = Path(folderOf(home), "$version.jpg")

    private fun folderOf(home: ProfileHome): Path =
        when (home) {
            ProfileHome.Original -> Path(deviceDir, FACE_FOLDER)
            is ProfileHome.Own -> Path(profileFolder(deviceDir, home), FACE_FOLDER)
        }
}
