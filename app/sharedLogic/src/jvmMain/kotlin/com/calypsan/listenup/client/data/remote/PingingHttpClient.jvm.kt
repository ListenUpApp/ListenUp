package com.calypsan.listenup.client.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import java.util.concurrent.TimeUnit
import kotlin.time.Duration

internal actual fun pingingHttpClient(
    pingInterval: Duration,
    config: HttpClientConfig<*>.() -> Unit,
): HttpClient =
    HttpClient(OkHttp) {
        engine {
            config { pingInterval(pingInterval.inWholeMilliseconds, TimeUnit.MILLISECONDS) }
        }
        config()
    }
