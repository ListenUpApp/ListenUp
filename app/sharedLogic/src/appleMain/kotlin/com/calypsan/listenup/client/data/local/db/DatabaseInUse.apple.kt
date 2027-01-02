package com.calypsan.listenup.client.data.local.db

import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

// kotlinx.coroutines has ThreadContextElement on the JVM only: https://github.com/Kotlin/kotlinx.coroutines/issues/3326
internal actual val callerContext: CoroutineContext = EmptyCoroutineContext

internal actual fun isCallerCancelled(): Boolean = false
