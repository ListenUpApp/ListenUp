package com.calypsan.listenup.server.plugins

import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall
import io.ktor.util.AttributeKey

/** The application's [TrustedProxies], put there at startup by `installTrustedProxies`. */
internal val TrustedProxiesKey = AttributeKey<TrustedProxies>("TrustedProxies")

/**
 * The address of the person behind this call: the connection's peer, or, when the peer is a trusted proxy, the
 * client it forwarded for (see [TrustedProxies]). Per-IP limits key on this, never on the forwarded header itself.
 */
internal fun ApplicationCall.clientAddress(): String {
    val peer = request.local.remoteAddress
    val proxies = application.attributes.getOrNull(TrustedProxiesKey) ?: return peer
    return proxies.clientAddress(peer, request.headers.getAll(HttpHeaders.XForwardedFor).orEmpty())
}
