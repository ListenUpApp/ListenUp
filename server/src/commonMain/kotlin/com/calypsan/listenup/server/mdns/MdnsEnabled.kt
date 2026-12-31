package com.calypsan.listenup.server.mdns

import io.ktor.server.config.ApplicationConfig

/**
 * Reads `mdns.enabled`: whether this server announces itself on the local network. On in every real
 * server, which gets the key from `ServerConfigDefaults` or `application.conf`. Off in code, so a
 * test that builds its own config can't put a server that is gone a moment later into the server
 * list of real devices nearby. Only a plain `false` turns a real server's announcement off.
 */
internal fun ApplicationConfig.mdnsEnabled(): Boolean {
    val configured = propertyOrNull("mdns.enabled") ?: return false
    return !configured.getString().trim().equals("false", ignoreCase = true)
}
