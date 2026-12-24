package com.calypsan.listenup.client.testing

import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.ImageRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import dev.mokkery.MockMode
import dev.mokkery.mock
import org.koin.core.module.Module
import org.koin.dsl.module

/** What a page's covers and photos resolve through, for a test that shows a whole page and has none of them. */
internal fun noPicturesModule(): Module =
    module {
        single<ImageRepository> { mock(MockMode.autofill) }
        single<ServerConfig> { mock(MockMode.autofill) }
        single<AuthSession> { mock(MockMode.autofill) }
    }
