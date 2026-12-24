package com.calypsan.listenup.client.di

import org.koin.core.Koin
import org.koin.mp.KoinPlatformTools

/** True from the moment one profile starts to close until the next one is ready. */
@Volatile
internal var isBetweenProfiles = false

/**
 * The open profile's graph, or null while the app moves between two of them, or before it has opened one.
 *
 * Whatever the system keeps for the life of the process (a content provider, a messaging service, a worker factory)
 * asks for this at each use and never keeps what it gets: the next use may be another person's. Whatever the system
 * can start at any moment asks too, because that moment may fall between two people.
 */
fun openProfileGraph(): Koin? = if (isBetweenProfiles) null else KoinPlatformTools.defaultContext().getOrNull()
