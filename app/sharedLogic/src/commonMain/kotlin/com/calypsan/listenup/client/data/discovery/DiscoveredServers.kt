package com.calypsan.listenup.client.data.discovery

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet

/**
 * The servers a platform's mDNS browser can currently see.
 *
 * The browser reports a service that goes away by its *service name* (the machine's host name),
 * which is neither the server's id nor the name people see, so every server is kept under the
 * service name that announced it.
 *
 * Resolving a service takes a moment, and it can be lost, or lost and found again, meanwhile.
 * [appeared] therefore hands out a [Sighting] to resolve against, and a result for a sighting that
 * has ended is ignored. Callbacks arrive on whatever thread the platform likes: every change is one
 * atomic update.
 */
internal class DiscoveredServers {
    /** One stay of a service on the network, from found to lost. Two stays are told apart by identity, not by name. */
    data class Sighting(
        val serviceName: String,
    )

    /** [servers] is keyed by service name, the most recently resolved last. */
    private data class Seen(
        val sightings: Map<String, Sighting> = emptyMap(),
        val servers: Map<String, DiscoveredServer> = emptyMap(),
    )

    private val seen = MutableStateFlow(Seen())

    /** The servers to offer: each id once, and one per address, the newest announcement winning. */
    fun observe(): Flow<List<DiscoveredServer>> = seen.map { it.servers.values.newestPerServer() }

    /** The browser found [serviceName]. Finding it again before it is lost is the same sighting. */
    fun appeared(serviceName: String): Sighting {
        val sighting = Sighting(serviceName)
        val updated =
            seen.updateAndGet { now ->
                if (serviceName in now.sightings) {
                    now
                } else {
                    now.copy(sightings = now.sightings + (serviceName to sighting))
                }
            }
        return updated.sightings[serviceName] ?: sighting
    }

    /** [sighting] resolved to [server]. Returns false, changing nothing, when the sighting has ended. */
    fun resolved(
        sighting: Sighting,
        server: DiscoveredServer,
    ): Boolean {
        val name = sighting.serviceName
        val updated =
            seen.updateAndGet { now ->
                if (now.sightings[name] !== sighting) {
                    now
                } else {
                    // Removed before it is added, so that it moves to the newest end.
                    now.copy(servers = now.servers - name + (name to server))
                }
            }
        return updated.sightings[name] === sighting
    }

    /** The browser lost [serviceName]. */
    fun lost(serviceName: String) {
        seen.update { Seen(sightings = it.sightings - serviceName, servers = it.servers - serviceName) }
    }

    /** Discovery stopped: nothing it found, or was still resolving, counts any more. */
    fun clear() {
        seen.value = Seen()
    }
}

/**
 * An older announcement is passed over rather than forgotten, so that a server hidden behind a
 * short-lived one at its address is listed again once that one goes.
 *
 * "The same address" is the same port on the same whole set of addresses: two machines running
 * Docker share `172.17.0.1` without being one server.
 */
private fun Collection<DiscoveredServer>.newestPerServer(): List<DiscoveredServer> =
    reversed()
        .distinctBy { it.id }
        .distinctBy { it.port to (it.additionalHosts + it.host).toSet() }
        .reversed()
