package com.calypsan.listenup.client.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.websocket.WebSockets
import kotlin.time.Duration

internal actual fun pingingHttpClient(
    pingInterval: Duration,
    config: HttpClientConfig<*>.() -> Unit,
): HttpClient =
    HttpClient {
        install(WebSockets) { pingIntervalMillis = pingInterval.inWholeMilliseconds }
        config()
    }
