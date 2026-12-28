package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.covertheme.AppleCoverPixelReader
import com.calypsan.listenup.client.data.repository.CoverThemeRepositoryImpl
import com.calypsan.listenup.client.domain.repository.CoverThemeRepository
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * The shared rule over ImageIO. iOS and the browser bind it; Android does not (its surfaces stay neutral under
 * Material You).
 */
internal actual val coverThemeModule: Module =
    module {
        single<CoverThemeRepository> { CoverThemeRepositoryImpl(reader = AppleCoverPixelReader(imageStorage = get())) }
    }
