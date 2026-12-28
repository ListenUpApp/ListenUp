package com.calypsan.listenup.client.data.local.db

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.calypsan.listenup.client.core.filesSearchPath
import com.calypsan.listenup.client.data.profile.ProfileStoragePaths
import org.koin.core.module.Module
import org.koin.dsl.module
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask

/**
 * Apple database location: the app's Documents directory.
 *
 * NSDocumentDirectory rather than NSHomeDirectory, because the database lock file (`.lck`) needs
 * write access and does not get it under the home directory on real devices.
 *
 * Construction lives in [buildConfigured] — this module only resolves the path.
 */
internal actual val platformDatabaseModule: Module =
    module {
        single {
            val databasePath = get<ProfileStoragePaths>().databasePath(::originalDatabasePath)

            Room
                .databaseBuilder<ListenUpDatabase>(name = databasePath)
                .buildConfigured(BundledSQLiteDriver())
        }
    }

/** The database's path from before profiles, where the device's first profile still keeps it. */
internal fun originalDatabasePath(): String {
    val urls = NSFileManager.defaultManager.URLsForDirectory(filesSearchPath, NSUserDomainMask)

    @Suppress("UNCHECKED_CAST")
    return (urls as List<NSURL>).first().path + "/listenup.db"
}
