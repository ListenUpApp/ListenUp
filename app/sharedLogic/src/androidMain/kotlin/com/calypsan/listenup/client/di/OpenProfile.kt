package com.calypsan.listenup.client.di

import org.koin.core.Koin
import org.koin.mp.KoinPlatformTools

/** True while a graph may be open but nobody's library is: on the profile list, and while someone signs in to join it. */
@Volatile
internal var isOutsideLibraries = false

/**
 * The open library's graph, or null while there is none: before one has opened, on the profile list, and while someone
 * new signs in, whose graph is for the sign-in screens alone.
 *
 * Whatever the system keeps for the life of the process (a content provider, a messaging service, a worker factory)
 * asks for this at each use and never keeps what it gets: the next use may be another person's. Whatever the system
 * can start at any moment asks too, because that moment may fall while nobody's library is open.
 */
fun openProfileGraph(): Koin? = if (isOutsideLibraries) null else KoinPlatformTools.defaultContext().getOrNull()
