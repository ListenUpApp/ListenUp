package com.calypsan.listenup.client.data.repository

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.calypsan.listenup.client.domain.repository.LocalNetworkAccess
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import kotlin.time.Duration.Companion.seconds
import java.net.UnknownHostException

private val logger = KotlinLogging.logger {}

/** How long a DNS lookup may take before the host is treated as unresolved. */
private val RESOLVE_TIMEOUT = 2.seconds

/**
 * Android's [LocalNetworkAccess]: a connection is blocked by the gate when the platform enforces
 * it, the user has not granted `ACCESS_LOCAL_NETWORK`, and the host is on the local network.
 *
 * Android gives no signal on the connection itself — a denied connect simply times out — so the
 * verdict is inferred from those three facts. For a plain hostname (`nas.lan`) the addresses are
 * resolved first: DNS is exempt from the permission, and only the address says whether the gate
 * applies. An mDNS `.local` name is classified directly, since resolving it is itself gated.
 *
 * The [facts] are injected so the decision runs on the host JVM; production reads them from the
 * device through [AndroidLocalNetworkFacts].
 */
internal class AndroidLocalNetworkAccess(
    private val facts: LocalNetworkFacts,
) : LocalNetworkAccess {
    override suspend fun isDeniedFor(
        host: String,
        port: Int,
    ): Boolean {
        if (isAllowed()) return false
        if (isLocalNetworkHost(host) || isAddressLiteral(host)) return isLocalNetworkHost(host)
        // A resolver that never answers must not hold the connect screen: past the bound, the host
        // is treated as unresolved, which never blames the permission.
        val addresses = withTimeoutOrNull(RESOLVE_TIMEOUT) { facts.resolveHost(host) }.orEmpty()
        return addresses.any(::isLocalNetworkHost)
    }

    override fun isAllowed(): Boolean = facts.sdkInt < LocalNetworkPermissionApi.ENFORCED || facts.isGranted()

    private fun isAddressLiteral(host: String): Boolean = ':' in host || host.all { it.isDigit() || it == '.' }
}

/** What the local-network gate decision reads from the device. */
internal interface LocalNetworkFacts {
    /** The platform's API level: the gate is enforced from [LocalNetworkPermissionApi.ENFORCED]. */
    val sdkInt: Int

    /** True once the user has granted `ACCESS_LOCAL_NETWORK`. */
    fun isGranted(): Boolean

    /** Every address [host] resolves to; empty when it does not resolve. */
    suspend fun resolveHost(host: String): List<String>
}

/** The device's own [LocalNetworkFacts]. */
internal class AndroidLocalNetworkFacts(
    private val context: Context,
) : LocalNetworkFacts {
    override val sdkInt: Int = Build.VERSION.SDK_INT

    override fun isGranted(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) ==
            PackageManager.PERMISSION_GRANTED

    override suspend fun resolveHost(host: String): List<String> = resolveAddresses(host)
}

/**
 * Every address [host] resolves to, off the main thread; empty when it does not resolve.
 * `getAllByName` blocks in the system resolver, so it runs interruptibly: the caller's timeout
 * interrupts the thread instead of waiting out the resolver's own.
 */
private suspend fun resolveAddresses(
    host: String,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
): List<String> =
    runInterruptible(ioDispatcher) {
        try {
            InetAddress.getAllByName(host).mapNotNull { it.hostAddress }
        } catch (e: UnknownHostException) {
            logger.debug(e) { "$host does not resolve; the local-network gate cannot be what blocked it" }
            emptyList()
        }
    }
