package com.calypsan.listenup.client.di

import com.calypsan.listenup.core.AppleSecureStorage
import com.calypsan.listenup.core.CachingSecureStorage
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.client.data.local.images.CommonImageStorage
import com.calypsan.listenup.client.data.local.images.AppleStoragePaths
import com.calypsan.listenup.client.data.local.images.StoragePaths
import com.calypsan.listenup.client.data.profile.ProfileSecureStorage
import com.calypsan.listenup.client.data.profile.ProfileStoragePaths
import com.calypsan.listenup.client.data.repository.AppleNetworkMonitor
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.download.excludeFromBackup
import org.koin.core.module.Module
import org.koin.dsl.module
import org.koin.dsl.onClose

/**
 * Apple (iOS/macOS) storage module.
 * Provides SecureStorage implementation using Apple Keychain Services.
 */
internal actual val platformStorageModule: Module =
    module {
        single<SecureStorage> {
            ProfileSecureStorage(CachingSecureStorage(AppleSecureStorage()), home = get())
        }

        single<StoragePaths> {
            AppleStoragePaths()
        }

        single<ImageStorage> {
            CommonImageStorage(
                storagePaths = get<ProfileStoragePaths>(),
                // Images are one download from the server; keep them out of the user's backups.
                markServerRecoverable = { directory -> val _ = excludeFromBackup(directory.toString()) },
            )
        }

        single<NetworkMonitor> {
            AppleNetworkMonitor()
        } onClose { (it as? AppleNetworkMonitor)?.stop() }
    }
