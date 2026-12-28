package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.domain.model.CoverThemeStyle
import com.calypsan.listenup.client.domain.model.CoverThemes
import com.calypsan.listenup.client.domain.repository.CoverThemeRepository
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.koin.core.module.Module
import org.koin.dsl.module

internal actual val coverThemeModule: Module =
    module {
        single<CoverThemeRepository> { NeutralCoverThemes }
    }

/** No cover has colours to give: the library the rule needs has no tvOS build. */
private object NeutralCoverThemes : CoverThemeRepository {
    override fun cached(
        bookId: BookId,
        coverHash: String?,
        style: CoverThemeStyle,
    ): CoverThemes? = null

    override fun observe(
        bookId: BookId,
        coverHash: String?,
        style: CoverThemeStyle,
    ): Flow<CoverThemes?> = flowOf(null)
}
