package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.data.repository.SearchRepositoryImpl
import com.calypsan.listenup.client.data.sync.FtsPopulator
import com.calypsan.listenup.client.data.sync.FtsPopulatorContract
import com.calypsan.listenup.client.domain.repository.AddableBookSearch
import com.calypsan.listenup.client.domain.repository.SearchRepository
import org.koin.core.module.Module
import org.koin.dsl.bind
import org.koin.dsl.binds
import org.koin.dsl.module

/**
 * Search aggregate Koin wiring — repository and FTS populator.
 *
 * Search is entirely local. The server has no search index: both ends ran the same FTS5
 * algorithm over the same synced corpus, so a server round trip returned nothing the client
 * could not compute itself, and it is gone.
 *
 * External dependencies (owned by other modules):
 *  - [com.calypsan.listenup.client.data.remote.ApiClientFactory] — `networkModule`
 *  - [com.calypsan.listenup.client.domain.repository.ServerConfig] — `settingsModule`
 *  - [com.calypsan.listenup.client.data.local.db.SearchDao] — `persistenceModule`
 *  - [com.calypsan.listenup.client.domain.repository.ImageStorage] — platform storage module
 *  - [com.calypsan.listenup.client.data.local.db.BookDao] — `persistenceModule`
 *  - [com.calypsan.listenup.client.data.local.db.ChapterDao] — `persistenceModule`
 *  - [com.calypsan.listenup.client.data.local.db.ContributorDao] — `persistenceModule`
 *  - [com.calypsan.listenup.client.data.local.db.SeriesDao] — `persistenceModule`
 */
internal val searchModule: Module =
    module {
        // FtsPopulator for rebuilding FTS tables after sync
        single {
            FtsPopulator(
                bookDao = get(),
                contributorDao = get(),
                seriesDao = get(),
                searchDao = get(),
                transactionRunner = get(),
            )
        } bind FtsPopulatorContract::class

        // SearchRepository — local FTS5 search, the only search path there is.
        single {
            SearchRepositoryImpl(
                searchDao = get(),
                seriesDao = get(),
                chapterDao = get(),
                imageStorage = get(),
            )
        } binds arrayOf(SearchRepository::class, AddableBookSearch::class)
    }
