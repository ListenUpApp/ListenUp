package com.calypsan.listenup.client.data.repository

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.test.core.app.ApplicationProvider
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowConnectivityManager
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

/**
 * Android cuts an app off its network a few seconds after it leaves the screen and gives it back on return. These
 * replay what Android 17 was seen to report around that, in the order it reported it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 35], shadows = [ShadowRoutes::class])
class AndroidNetworkMonitorTest {
    private val connectivity =
        ApplicationProvider
            .getApplicationContext<Context>()
            .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val android = Shadow.extract<ShadowRoutes>(connectivity)

    private val wifi = ShadowNetwork.newInstance(100)
    private val mobile = ShadowNetwork.newInstance(101)
    private val vpn = ShadowNetwork.newInstance(102)

    private val homeWifi = capabilities(NetworkCapabilities.TRANSPORT_WIFI)
    private val mobileData = capabilities(NetworkCapabilities.TRANSPORT_CELLULAR, isUnmetered = false)
    private val vpnOverWifi = capabilities(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_VPN)

    private fun monitor() = AndroidNetworkMonitor(ApplicationProvider.getApplicationContext())

    @Test
    fun `a Wi-Fi change while the app is blocked does not leave it offline on return`() {
        android.connect(wifi, homeWifi)
        android.route(wifi, homeWifi)
        val monitor = monitor()

        android.block(wifi)
        android.connect(wifi, homeWifi)
        android.unblock(wifi)

        monitor.isOnline() shouldBe true
    }

    @Test
    fun `a VPN that came up while the app was blocked does not leave it offline on return`() {
        android.connect(mobile, mobileData)
        android.route(mobile, mobileData)
        val monitor = monitor()

        android.block(mobile)
        android.connect(mobile, mobileData)
        android.route(vpn, vpnOverWifi)
        android.unblock(vpn)

        monitor.isOnline() shouldBe true
    }

    @Test
    fun `a blocked app is offline, whatever network it is on`() {
        android.connect(wifi, homeWifi)
        android.route(wifi, homeWifi)
        val monitor = monitor()

        android.block(wifi)
        monitor.isOnline() shouldBe false

        android.route(vpn, vpnOverWifi)
        monitor.isOnline() shouldBe false
    }

    @Test
    fun `being blocked says nothing about whether the network is metered or local`() {
        android.connect(wifi, homeWifi)
        android.route(wifi, homeWifi)
        val monitor = monitor()

        android.block(wifi)
        android.connect(wifi, homeWifi)

        monitor.onUnmeteredNetworkFlow.value shouldBe true
        monitor.onLocalNetworkFlow.value shouldBe true
    }

    @Test
    fun `a VPN going away leaves the app online over the network beneath it`() {
        android.connect(wifi, homeWifi)
        android.route(vpn, vpnOverWifi)
        val monitor = monitor()

        android.route(wifi, homeWifi)

        monitor.isOnline() shouldBe true
    }

    @Test
    fun `losing the last network is offline, and the next one is online`() {
        android.connect(wifi, homeWifi)
        android.route(wifi, homeWifi)
        val monitor = monitor()

        android.disconnect(wifi)
        android.loseRoute(wifi)
        monitor.isOnline() shouldBe false
        monitor.onUnmeteredNetworkFlow.value shouldBe false
        monitor.onLocalNetworkFlow.value shouldBe false

        android.connect(mobile, mobileData)
        android.route(mobile, mobileData)
        monitor.isOnline() shouldBe true
        monitor.onUnmeteredNetworkFlow.value shouldBe false
        monitor.onLocalNetworkFlow.value shouldBe false
    }

    @Test
    fun `home Wi-Fi without internet is still the local network while traffic goes over mobile data`() {
        android.connect(wifi, homeWifi)
        android.connect(mobile, mobileData)
        android.route(mobile, mobileData)

        val monitor = monitor()

        monitor.isOnline() shouldBe true
        monitor.onUnmeteredNetworkFlow.value shouldBe false
        monitor.onLocalNetworkFlow.value shouldBe true
    }
}

private fun capabilities(
    vararg transports: Int,
    isUnmetered: Boolean = true,
): NetworkCapabilities =
    ShadowNetworkCapabilities.newInstance().also { capabilities ->
        val shadow = shadowOf(capabilities)
        transports.forEach(shadow::addTransportType)
        shadow.addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (isUnmetered) shadow.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

/**
 * Tells the callbacks for the app's own route apart from those for a request, which Robolectric keeps in one set. A
 * request leaves VPNs out unless it asks for them, so [connect] is for the networks beneath one and [route] for all.
 */
@Implements(ConnectivityManager::class)
class ShadowRoutes : ShadowConnectivityManager() {
    private val routeCallbacks = mutableSetOf<ConnectivityManager.NetworkCallback>()
    private val requestCallbacks = mutableSetOf<ConnectivityManager.NetworkCallback>()
    private val connected = mutableMapOf<Network, NetworkCapabilities>()
    private var route: Pair<Network, NetworkCapabilities>? = null
    private var isBlocked = false

    /** [network] connects or, if it already is, changes. */
    fun connect(
        network: Network,
        capabilities: NetworkCapabilities,
    ) {
        setNetworkCapabilities(network, capabilities)
        connected[network] = capabilities
        requestCallbacks.forEach { it.report(network, capabilities) }
    }

    fun disconnect(network: Network) {
        connected -= network
        requestCallbacks.forEach { it.onLost(network) }
    }

    /** The app's traffic goes over [network] from here on. */
    fun route(
        network: Network,
        capabilities: NetworkCapabilities,
    ) {
        setNetworkCapabilities(network, capabilities)
        route = network to capabilities
        routeCallbacks.forEach { it.report(network, capabilities) }
    }

    fun loseRoute(network: Network) {
        route = null
        routeCallbacks.forEach { it.onLost(network) }
    }

    fun block(network: Network) {
        setBlocked(network, blocked = true)
    }

    fun unblock(network: Network) {
        setBlocked(network, blocked = false)
    }

    private fun setBlocked(
        network: Network,
        blocked: Boolean,
    ) {
        isBlocked = blocked
        (routeCallbacks + requestCallbacks).forEach { it.onBlockedStatusChanged(network, blocked) }
    }

    private fun ConnectivityManager.NetworkCallback.report(
        network: Network,
        capabilities: NetworkCapabilities,
    ) {
        onAvailable(network)
        onCapabilitiesChanged(network, capabilities)
        onBlockedStatusChanged(network, isBlocked)
    }

    /** `ConnectivityManager.getActiveNetwork` answers null while the app is blocked. */
    @Implementation
    override fun getActiveNetwork(): Network? = route?.run { first.takeUnless { isBlocked } }

    @Implementation
    override fun registerNetworkCallback(
        request: NetworkRequest,
        networkCallback: ConnectivityManager.NetworkCallback,
    ) {
        requestCallbacks += networkCallback
        connected.forEach { [network, capabilities] -> networkCallback.report(network, capabilities) }
    }

    @Implementation
    override fun registerDefaultNetworkCallback(networkCallback: ConnectivityManager.NetworkCallback) {
        routeCallbacks += networkCallback
        route?.let { [network, capabilities] -> networkCallback.report(network, capabilities) }
    }
}
