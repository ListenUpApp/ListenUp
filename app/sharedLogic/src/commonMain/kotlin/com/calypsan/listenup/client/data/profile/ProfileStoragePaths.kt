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
                is ProfileHome.Own -> Path(device.filesDir, PROFILES_DIR, home.id.value)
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
