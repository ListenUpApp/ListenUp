package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.profile.ProfileStoragePaths
import org.koin.core.module.Module
import org.koin.dsl.module

/** Opens [home]'s storage. Everything kept for a person reads its place from here. */
internal fun profileModule(home: ProfileHome): Module =
    module {
        single<ProfileHome> { home }
        single { ProfileStoragePaths(device = get(), home = get()) }
    }
