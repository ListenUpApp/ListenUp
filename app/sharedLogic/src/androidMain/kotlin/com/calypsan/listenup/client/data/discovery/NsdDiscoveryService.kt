package com.calypsan.listenup.client.data.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

private val logger = KotlinLogging.logger {}

/**
 * Android implementation of [ServerDiscoveryService] using NsdManager.
 *
 * Discovers ListenUp servers advertising via mDNS on the local network.
 * Service type: _listenup._tcp
 *
 * TXT record parsing:
 * - id: Server's unique identifier (required)
 * - name: Human-readable name (required)
 * - version: Server version (required)
 * - api: API version (required)
 * - remote: Remote URL (optional)
 */
internal class NsdDiscoveryService(
    context: Context,
) : ServerDiscoveryService {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val servers = DiscoveredServers()

    /** Whose browse this is, from the moment it is asked for: the system says that it runs only a while later. */
    @Volatile
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val resolveExecutors = ResolveExecutorOwner()

    /** Pre-API-34 resolves, one at a time: the legacy resolver fails an overlapping one. */
    private val legacyResolves = LegacyResolveQueue<LegacyResolve>(::startLegacyResolve)

    /** API-34 resolve callbacks registered and not yet unregistered — dropped when discovery stops. */
    private val pendingResolutions = java.util.Collections.synchronizedSet(mutableSetOf<Any>())

    private fun unregisterPendingResolutions() {
        legacyResolves.clear()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val pending =
            synchronized(pendingResolutions) { pendingResolutions.toList().also { pendingResolutions.clear() } }
        pending.forEach { callback ->
            try {
                nsdManager.unregisterServiceInfoCallback(callback as NsdManager.ServiceInfoCallback)
            } catch (e: IllegalArgumentException) {
                // Already unregistered by its own completion; nothing to release.
                logger.debug(e) { "ServiceInfoCallback was already unregistered" }
            }
        }
    }

    /** One queued legacy resolve, and the sighting its result belongs to. */
    private data class LegacyResolve(
        val serviceInfo: NsdServiceInfo,
        val sighting: DiscoveredServers.Sighting,
    )

    companion object {
        private const val SERVICE_TYPE = "_listenup._tcp."
    }

    override fun discover(): Flow<List<DiscoveredServer>> = servers.observe()

    // NsdManager drops a browse the permission blocks without a callback, so there is nothing to
    // report here; ServerSelectScreen learns of the denial from the permission request instead.
    override fun observeLocalNetworkDenied(): Flow<Boolean> = flowOf(false)

    override fun startDiscovery() {
        if (discoveryListener != null) {
            logger.debug { "Discovery already running" }
            return
        }

        logger.info { "Starting mDNS discovery for service type: '$SERVICE_TYPE'" }

        val listener =
            object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) {
                    logger.info { "mDNS discovery started successfully for: '$serviceType'" }
                }

                override fun onDiscoveryStopped(serviceType: String) {
                    logger.info { "mDNS discovery stopped for: '$serviceType'" }
                    // The end of a browse that another has followed by now says nothing about that one.
                    if (discoveryListener !== this) return
                    discoveryListener = null
                    // Mirrors stopDiscovery: the system can stop discovery without going through it.
                    unregisterPendingResolutions()
                }

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    logger.info {
                        "mDNS service found: name='${serviceInfo.serviceName}', type='${serviceInfo.serviceType}'"
                    }
                    resolveService(serviceInfo, servers.appeared(serviceInfo.serviceName))
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    logger.info { "mDNS service lost: name='${serviceInfo.serviceName}'" }
                    servers.lost(serviceInfo.serviceName)
                }

                override fun onStartDiscoveryFailed(
                    serviceType: String,
                    errorCode: Int,
                ) {
                    val errorName = nsdErrorCodeToString(errorCode)
                    logger.error {
                        "mDNS discovery start FAILED: errorCode=$errorCode ($errorName), serviceType='$serviceType'"
                    }
                    if (discoveryListener === this) discoveryListener = null
                }

                override fun onStopDiscoveryFailed(
                    serviceType: String,
                    errorCode: Int,
                ) {
                    val errorName = nsdErrorCodeToString(errorCode)
                    logger.error { "mDNS discovery stop FAILED: errorCode=$errorCode ($errorName)" }
                }
            }

        discoveryListener = listener
        try {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            logger.error(e) { "Failed to start discovery" }
            discoveryListener = null
        }
    }

    override fun stopDiscovery() {
        val listener = discoveryListener
        if (listener == null) {
            logger.debug { "Discovery not running, nothing to stop" }
            return
        }

        logger.info { "Stopping mDNS discovery" }
        try {
            nsdManager.stopServiceDiscovery(listener)
        } catch (e: Exception) {
            logger.error(e) { "Failed to stop discovery" }
        }
        discoveryListener = null
        // Resolutions still in flight belong to the discovery that just stopped. The executor they
        // deliver on is NOT shut down — NsdManager may still post to it (see ResolveExecutorOwner).
        unregisterPendingResolutions()
        // Also drop the resolved-servers cache: a prior session's resolution of the server at its OLD
        // IP must not linger and short-circuit the next relocate with a stale localUrl. Leaving it is
        // why a relaunch (which starts with an empty map) recovered a moved server but a running
        // relocate did not — 006.
        servers.clear()
    }

    private fun resolveService(
        serviceInfo: NsdServiceInfo,
        sighting: DiscoveredServers.Sighting,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // API 34+: Use the new ServiceInfoCallback API
            resolveServiceModern(serviceInfo, sighting)
        } else {
            // API 33 and below: the deprecated ResolveListener API, one resolve at a time
            legacyResolves.enqueue(LegacyResolve(serviceInfo, sighting))
        }
    }

    /**
     * Starts one legacy resolve. The listener reports back with the [resolve] the queue holds,
     * not the instance NsdManager passes to the callback, so the queue recognises its own resolve.
     */
    @Suppress("DEPRECATION")
    private fun startLegacyResolve(resolve: LegacyResolve) {
        val resolveListener =
            object : NsdManager.ResolveListener {
                override fun onResolveFailed(
                    failedInfo: NsdServiceInfo,
                    errorCode: Int,
                ) {
                    logger.error {
                        "Resolve failed for ${failedInfo.serviceName}: $errorCode (${nsdErrorCodeToString(errorCode)})"
                    }
                    legacyResolves.onFailed(resolve, errorCode)
                }

                @Suppress("DEPRECATION")
                override fun onServiceResolved(resolvedInfo: NsdServiceInfo) {
                    val hostAddress = resolvedInfo.host?.hostAddress
                    logger.debug {
                        "Resolved: ${resolvedInfo.serviceName} at ${hostAddress ?: "unknown host"}:${resolvedInfo.port}"
                    }
                    addResolved(resolve.sighting, resolvedInfo)
                    legacyResolves.onResolved(resolve)
                }
            }

        try {
            nsdManager.resolveService(resolve.serviceInfo, resolveListener)
        } catch (e: Exception) {
            logger.error(e) { "Failed to resolve service" }
            legacyResolves.onFailed(resolve, NsdManager.FAILURE_INTERNAL_ERROR)
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun resolveServiceModern(
        serviceInfo: NsdServiceInfo,
        sighting: DiscoveredServers.Sighting,
    ) {
        val executor = resolveExecutors.acquire()
        var callback: NsdManager.ServiceInfoCallback? = null

        callback =
            object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                    logger.error { "ServiceInfoCallback registration failed: $errorCode" }
                }

                override fun onServiceUpdated(resolvedInfo: NsdServiceInfo) {
                    val hostAddress = resolvedInfo.hostAddresses.firstOrNull()?.hostAddress
                    logger.debug {
                        "Resolved: ${resolvedInfo.serviceName} at ${hostAddress ?: "unknown host"}:${resolvedInfo.port}"
                    }
                    addResolved(sighting, resolvedInfo)
                    // Unregister after successful resolution
                    callback?.let(::unregisterResolution)
                }

                override fun onServiceLost() {
                    logger.debug { "Service lost during resolution: ${serviceInfo.serviceName}" }
                    callback?.let(::unregisterResolution)
                }

                override fun onServiceInfoCallbackUnregistered() {
                    logger.debug { "ServiceInfoCallback unregistered for ${serviceInfo.serviceName}" }
                }
            }

        try {
            nsdManager.registerServiceInfoCallback(serviceInfo, executor, callback)
            pendingResolutions += callback
        } catch (e: Exception) {
            logger.error(e) { "Failed to register service info callback" }
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun unregisterResolution(callback: NsdManager.ServiceInfoCallback) {
        // Removed first: stopDiscovery may be unregistering the same callback concurrently.
        if (pendingResolutions.remove(callback)) {
            try {
                nsdManager.unregisterServiceInfoCallback(callback)
            } catch (e: IllegalArgumentException) {
                logger.debug(e) { "ServiceInfoCallback was already unregistered" }
            }
        }
    }

    private fun addResolved(
        sighting: DiscoveredServers.Sighting,
        resolvedInfo: NsdServiceInfo,
    ) {
        val server = parseDiscoveredServer(resolvedInfo)
        when {
            server == null -> {
                logger.warn { "Failed to parse server: ${sighting.serviceName}" }
            }

            servers.resolved(sighting, server) -> {
                logger.info { "Server discovered: ${server.name} (${server.id}) at ${server.localUrl}" }
            }

            else -> {
                logger.debug { "Resolved after the service was lost: ${sighting.serviceName}" }
            }
        }
    }

    private fun parseDiscoveredServer(serviceInfo: NsdServiceInfo): DiscoveredServer? {
        // All resolved addresses, best-first: a multi-homed server resolves to several, and the first
        // NsdManager returns can be unroutable (a docker-bridge / VPN address). Keep them all.
        val hosts = getHostAddresses(serviceInfo)
        val host = hosts.firstOrNull() ?: return null
        val port = serviceInfo.port

        // Parse TXT records (available on Android 7.0+)
        val txtRecords = parseTxtRecords(serviceInfo)

        val id = txtRecords["id"] ?: return null
        val name = txtRecords["name"] ?: serviceInfo.serviceName
        val apiVersion = txtRecords["api"] ?: "v1"
        val serverVersion = txtRecords["version"] ?: "unknown"
        val remoteUrl = txtRecords["remote"]

        return DiscoveredServer(
            id = id,
            name = name,
            host = host,
            port = port,
            apiVersion = apiVersion,
            serverVersion = serverVersion,
            remoteUrl = remoteUrl,
            additionalHosts = hosts.drop(1),
        )
    }

    @Suppress("DEPRECATION")
    private fun getHostAddresses(serviceInfo: NsdServiceInfo): List<String> =
        rankHostAddresses(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                serviceInfo.hostAddresses.mapNotNull { it.hostAddress }
            } else {
                listOfNotNull(serviceInfo.host?.hostAddress)
            },
        )

    private fun parseTxtRecords(serviceInfo: NsdServiceInfo): Map<String, String> {
        val result = mutableMapOf<String, String>()

        // NsdServiceInfo.attributes is available on API 21+
        try {
            val attributes = serviceInfo.attributes
            for ([key, value] in attributes) {
                if (value != null) {
                    result[key] = String(value, Charsets.UTF_8)
                }
            }
        } catch (e: Exception) {
            logger.error(e) { "Failed to parse TXT records" }
        }

        return result
    }

    /**
     * Convert NSD error codes to human-readable strings for debugging.
     */
    private fun nsdErrorCodeToString(errorCode: Int): String =
        when (errorCode) {
            NsdManager.FAILURE_INTERNAL_ERROR -> "FAILURE_INTERNAL_ERROR"
            NsdManager.FAILURE_ALREADY_ACTIVE -> "FAILURE_ALREADY_ACTIVE"
            NsdManager.FAILURE_MAX_LIMIT -> "FAILURE_MAX_LIMIT"
            else -> "UNKNOWN_ERROR"
        }
}
