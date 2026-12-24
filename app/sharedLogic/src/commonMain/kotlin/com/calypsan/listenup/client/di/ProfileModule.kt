package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.profile.ProfileStoragePaths
import org.koin.core.module.Module
import org.koin.dsl.module

/** Whose storage this graph opens. Everything kept for a person reads its place from here. */
internal val profileModule: Module =
    module {
        single<ProfileHome> { ProfileHome.Original }
        single { ProfileStoragePaths(device = get(), home = get()) }
    }
