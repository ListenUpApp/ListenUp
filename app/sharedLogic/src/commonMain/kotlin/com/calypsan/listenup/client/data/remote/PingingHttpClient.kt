package com.calypsan.listenup.client.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import kotlin.time.Duration

/**
 * This platform's HTTP client, whose WebSockets fail once the other end has stopped answering pings.
 *
 * Ktor's `WebSockets { pingIntervalMillis }` reaches only the engines that leave the protocol to Ktor, which here is
 * Darwin. OkHttp pings by itself, when its own client says so, and a browser can't be asked to.
 */
internal expect fun pingingHttpClient(
    pingInterval: Duration,
    config: HttpClientConfig<*>.() -> Unit,
): HttpClient
