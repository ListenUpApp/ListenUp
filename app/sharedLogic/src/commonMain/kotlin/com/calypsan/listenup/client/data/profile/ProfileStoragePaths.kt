package com.calypsan.listenup.client.data.profile

import com.calypsan.listenup.client.data.local.images.StoragePaths
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

private const val PROFILES_DIR = "profiles"
private const val DATABASE_NAME = "listenup.db"

/**
 * [StoragePaths] for what belongs to one person: downloads, images, documents and the database.
 *
 * Asking Koin for a plain [StoragePaths] gives the device's own folder, which holds only what everyone shares, such
 * as the log.
 */
internal class ProfileStoragePaths(
    private val device: StoragePaths,
    private val home: ProfileHome,
) : StoragePaths {
    override val filesDir: Path
        get() =
            when (home) {
                ProfileHome.Original -> device.filesDir
                is ProfileHome.Own -> profileFolder(device.filesDir, home)
            }

    /** This profile's database file. [original] is the platform's path from before profiles. Creates the folder. */
    fun databasePath(original: () -> String): String =
        when (home) {
            ProfileHome.Original -> {
                original()
            }

            is ProfileHome.Own -> {
                SystemFileSystem.createDirectories(filesDir)
                Path(filesDir, DATABASE_NAME).toString()
            }
        }
}

/** The homes that have a folder of their own under [deviceDir]. */
internal fun profileFolders(deviceDir: Path): List<ProfileHome.Own> {
    val parent = Path(deviceDir, PROFILES_DIR)
    if (!SystemFileSystem.exists(parent)) return []
    return SystemFileSystem
        .list(parent)
        .asSequence()
        .map { it.name }
        .filter(::isProfileId)
        .sorted()
        .map { ProfileHome.Own(ProfileId(it)) }
        .toList()
}

/** Where [home] keeps everything it has. */
internal fun profileFolder(
    deviceDir: Path,
    home: ProfileHome.Own,
): Path = Path(deviceDir, PROFILES_DIR, home.id.value)
