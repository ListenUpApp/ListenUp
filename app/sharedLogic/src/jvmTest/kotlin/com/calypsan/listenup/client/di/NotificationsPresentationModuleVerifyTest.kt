package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.domain.repository.HardcoverRepository
import com.calypsan.listenup.client.domain.repository.NotificationRepository
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.client.domain.repository.UserPreferencesRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import kotlinx.coroutines.CoroutineScope
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.test.verify.verify

/**
 * Leaf verify for [notificationsPresentationModule]. Per the architecture rubric every leaf Koin
 * module is covered by a `module.verify()` test in commonTest. The whitelist enumerates
 * dependencies the notification ViewModels pull in but other modules own:
 *
 *  - [NotificationRepository] — owned by `notificationClientModule`.
 *  - [UserRepository] and [PermissionsRepository] — owned by `socialModule` (whose notifications these are).
 *  - [UserPreferencesRepository] — owned by `settingsModule`.
 *  - [HardcoverRepository] — owned by `hardcoverClientModule` (whether Hardcover's notifications have a row).
 *  - [ErrorBus] — owned by `appCoreModule`.
 *  - [CoroutineScope] — the app-lifetime scope mark-read runs on, owned by the platform core module.
 */
@OptIn(KoinExperimentalAPI::class)
class NotificationsPresentationModuleVerifyTest :
    FunSpec({

        test("notificationsPresentationModule wires up against its declared external dependencies") {
            notificationsPresentationModule.verify(
                extraTypes =
                    [
                        NotificationRepository::class,
                        UserRepository::class,
                        PermissionsRepository::class,
                        UserPreferencesRepository::class,
                        HardcoverRepository::class,
                        ErrorBus::class,
                        CoroutineScope::class,
                    ],
            )
        }
    })
