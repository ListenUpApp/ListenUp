package com.calypsan.listenup.client.domain.repository

import kotlinx.coroutines.flow.StateFlow

/**
 * Interface for monitoring network connectivity.
 *
 * Used by SearchRepository to determine whether to use server search
 * (online) or fall back to local FTS search (offline).
 *
 * Also used by DownloadManager to enforce WiFi-only download constraint.
 *
 * "Online" means this app has a usable route right now, one the system lets it use — NOT that the
 * public internet was reached. ListenUp servers are self-hosted and are routinely LAN-only. Whether the
 * server responds is decided by `ConnectionHealthStore`, not here.
 *
 * Platform-specific implementations:
 * - Android: ConnectivityManager with NetworkCallback
 * - iOS: `NWPathMonitor`
 */
interface NetworkMonitor {
    /**
     * Current online status.
     *
     * Returns true if this app has a usable route.
     * This is a snapshot—use [onlineFlow] for reactive updates.
     */
    fun isOnline(): Boolean

    /**
     * Observable network state.
     *
     * Emits true when the app has a usable route, false when it is lost or the system keeps the app off it.
     * Use this for reactive UI updates (e.g., showing offline indicator).
     */
    val onlineFlow: StateFlow<Boolean>

    /**
     * Observable unmetered network state (WiFi, ethernet).
     *
     * Emits true when connected to an unmetered network (WiFi, ethernet),
     * false when on metered (cellular) or no network.
     *
     * Used by download queue to show "Waiting for WiFi" state when
     * WiFi-only downloads is enabled but device is on cellular.
     */
    val onUnmeteredNetworkFlow: StateFlow<Boolean>

    /**
     * Observable "on a local network" state.
     *
     * Emits true while any connected network is Wi-Fi or Ethernet — whichever network the system
     * routes traffic over. A phone on home Wi-Fi without internet usually has cellular as its
     * active network, yet it is still on the server's LAN; a metered Wi-Fi is still a LAN. Used to
     * decide whether searching the LAN for a moved server can help.
     */
    val onLocalNetworkFlow: StateFlow<Boolean>
}
