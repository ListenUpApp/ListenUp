package com.calypsan.listenup.client.data.repository

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The connectivity facts [AndroidNetworkMonitor] reads off one network: the one the
 * app's traffic goes over for [NetworkStatusPolicy.isOnline] and [NetworkStatusPolicy.isUnmetered],
 * every connected network for [NetworkStatusPolicy.isOnLocalNetwork].
 *
 * [isValidated] is recorded but deliberately NOT used by [NetworkStatusPolicy] — see its KDoc.
 * Carrying it keeps the omission explicit rather than invisible.
 */
internal data class NetworkFacts(
    val hasInternetRoute: Boolean,
    val isValidated: Boolean,
    val isUnmetered: Boolean,
    /** Wi-Fi or Ethernet: a transport that puts the device on a local network. */
    val isLocalTransport: Boolean,
) {
    companion object {
        /** No network at all. */
        val NONE =
            NetworkFacts(hasInternetRoute = false, isValidated = false, isUnmetered = false, isLocalTransport = false)
    }
}

/**
 * Turns [NetworkFacts] into the booleans [NetworkMonitor] exposes. Pure, so the decision is
 * testable without a `ConnectivityManager`.
 *
 * **`NET_CAPABILITY_VALIDATED` is deliberately not required.** Android sets it only after its
 * captive-portal probe reaches the public internet. ListenUp servers are self-hosted, and the
 * flagship case is a server on the user's own LAN — where a WAN-less, air-gapped, captive or
 * probe-blocked network never validates. Gating on it made the client declare itself offline
 * while the server was reachable on the same subnet: no sync drain, no foreground catch-up, no
 * repository fetch-on-miss. `NET_CAPABILITY_INTERNET` ("this network offers a route") is the
 * honest signal, and it matches `AppleNetworkMonitor`'s `nw_path_status_satisfied`, so the two
 * platforms finally mean the same thing by "online".
 *
 * Whether the *server* is actually reachable is decided downstream by
 * [com.calypsan.listenup.client.data.connection.ConnectionHealthStore], which is evidence-based;
 * a route with nothing behind it costs one failed RPC, not a wedged client.
 */
internal object NetworkStatusPolicy {
    /** [isBlocked]: Android keeps the app off the network, as it does soon after the app leaves the screen. */
    fun isOnline(
        facts: NetworkFacts,
        isBlocked: Boolean,
    ): Boolean = facts.hasInternetRoute && !isBlocked

    /** Says nothing about [isOnline]'s block: a blocked app on Wi-Fi isn't waiting for Wi-Fi. */
    fun isUnmetered(facts: NetworkFacts): Boolean = facts.hasInternetRoute && facts.isUnmetered

    /**
     * On a local network when ANY connected network is Wi-Fi or Ethernet, not only the active one:
     * with home Wi-Fi up but its internet down, Android routes over cellular, yet the server is
     * still on the Wi-Fi. Metering and validation are irrelevant to whether there is a LAN.
     */
    fun isOnLocalNetwork(connected: Collection<NetworkFacts>): Boolean = connected.any { it.isLocalTransport }
}

/**
 * Android implementation of [NetworkMonitor] using ConnectivityManager.
 *
 * "Online" means this app's own traffic has an internet ROUTE (`NET_CAPABILITY_INTERNET`) and Android lets the app use
 * it now — deliberately not that Android validated the route; see [NetworkStatusPolicy]. Android cuts an app off its
 * network a few seconds after it leaves the screen, and all it says on return is
 * [ConnectivityManager.NetworkCallback.onBlockedStatusChanged].
 *
 * Everything comes from what the callbacks deliver, never from asking `ConnectivityManager` inside one: an answer read
 * there may be out of date, and `getActiveNetwork` is null while the app is blocked, which says nothing about the
 * network. See https://developer.android.com/reference/android/net/ConnectivityManager.NetworkCallback.
 *
 * Lifecycle: Should be created once and kept alive for the app's lifetime.
 * The network callbacks are registered in init and live as long as the open profile: [stop] removes them. The system
 * allows an app only so many, so ones left behind at every profile switch would end in a crash.
 *
 * @param context Application context for accessing ConnectivityManager
 */
@SuppressLint("MissingPermission") // Permission declared in app module manifest
class AndroidNetworkMonitor(
    context: Context,
) : NetworkMonitor {
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as ConnectivityManager

    /** The network this app's traffic goes over: Wi-Fi, mobile data, or a VPN on top of either. */
    private var route = currentRoute()

    /** Whether Android keeps this app off [route]. */
    private var isBlocked = false

    /** Every connected network beneath a VPN, not only the one in use. */
    private val connected = mutableMapOf<Network, NetworkFacts>()

    override val onlineFlow: StateFlow<Boolean>
        field = MutableStateFlow(NetworkStatusPolicy.isOnline(route, isBlocked))

    override val onUnmeteredNetworkFlow: StateFlow<Boolean>
        field = MutableStateFlow(NetworkStatusPolicy.isUnmetered(route))

    override val onLocalNetworkFlow: StateFlow<Boolean>
        field = MutableStateFlow(NetworkStatusPolicy.isOnLocalNetwork([route]))

    /**
     * Follows the app's own route, VPNs included. A new route is always followed by its capabilities and then by
     * whether it is blocked, so [isBlocked] stands until Android says otherwise.
     */
    private val routeCallback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(
                network: Network,
                capabilities: NetworkCapabilities,
            ) = routeChanged(factsOf(capabilities))

            override fun onLost(network: Network) = routeChanged(NetworkFacts.NONE)

            override fun onBlockedStatusChanged(
                network: Network,
                blocked: Boolean,
            ) {
                isBlocked = blocked
                routeChanged(route)
            }
        }

    /** Follows every network that could hold the server's LAN, whichever one the route goes over. */
    private val connectedCallback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(
                network: Network,
                capabilities: NetworkCapabilities,
            ) {
                connected[network] = factsOf(capabilities)
                connectedChanged()
            }

            override fun onLost(network: Network) {
                connected -= network
                connectedChanged()
            }
        }

    init {
        connectivityManager.registerDefaultNetworkCallback(routeCallback)
        connectivityManager.registerNetworkCallback(
            NetworkRequest
                .Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build(),
            connectedCallback,
        )
    }

    override fun isOnline(): Boolean = onlineFlow.value

    /** Stops watching. The flows keep their last answer. Call it once. */
    internal fun stop() {
        connectivityManager.unregisterNetworkCallback(routeCallback)
        connectivityManager.unregisterNetworkCallback(connectedCallback)
    }

    private fun routeChanged(facts: NetworkFacts) {
        route = facts
        onlineFlow.value = NetworkStatusPolicy.isOnline(route, isBlocked)
        onUnmeteredNetworkFlow.value = NetworkStatusPolicy.isUnmetered(route)
    }

    private fun connectedChanged() {
        onLocalNetworkFlow.value = NetworkStatusPolicy.isOnLocalNetwork(connected.values)
    }

    /** The route before the first callback, so whoever asks right after start isn't told "offline". */
    private fun currentRoute(): NetworkFacts =
        connectivityManager
            .getNetworkCapabilities(connectivityManager.activeNetwork)
            ?.let(::factsOf)
            ?: NetworkFacts.NONE

    private fun factsOf(capabilities: NetworkCapabilities): NetworkFacts =
        NetworkFacts(
            hasInternetRoute = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            isValidated = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            isUnmetered = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            isLocalTransport =
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
        )
}
