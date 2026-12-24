package com.calypsan.listenup.client.data.local.db

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.calypsan.listenup.client.data.local.images.JvmStoragePaths
import com.calypsan.listenup.client.data.profile.ProfileStoragePaths
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * Desktop database location: `{appDataDir}/data/listenup.db`.
 * - Windows: `%APPDATA%/ListenUp/data/listenup.db`
 * - Linux: `~/.local/share/listenup/data/listenup.db`
 *
 * Construction lives in [buildConfigured] — this module only resolves the path.
 */
internal actual val platformDatabaseModule: Module =
    module {
        single {
            val storagePaths: JvmStoragePaths = get()
            val databasePath = get<ProfileStoragePaths>().databasePath { storagePaths.getDatabasePath() }
            Room
                .databaseBuilder<ListenUpDatabase>(name = databasePath)
                .buildConfigured(BundledSQLiteDriver())
        }
    }
