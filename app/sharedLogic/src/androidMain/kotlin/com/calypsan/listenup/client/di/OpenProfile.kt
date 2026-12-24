package com.calypsan.listenup.client.di

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import org.koin.core.Koin
import org.koin.core.qualifier.named
import org.koin.mp.KoinPlatformTools

/**
 * The open profile's graph, or null while one is closing or none is open.
 *
 * Whatever the system keeps for the life of the process (a content provider, a messaging service, a worker factory)
 * asks for this at each use and never keeps what it gets: the next use may be another person's. Whatever the system
 * can start at any moment asks too, because that moment may fall between two people.
 */
fun openProfileGraph(): Koin? =
    KoinPlatformTools
        .defaultContext()
        .getOrNull()
        ?.takeIf { it.getOrNull<CoroutineScope>(named("appScope"))?.isActive != false }
