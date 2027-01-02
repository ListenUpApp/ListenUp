package com.calypsan.listenup.client.data.local.db

import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

internal actual val READER_CONNECTIONS: Int = 0

internal actual val callerContext: CoroutineContext = EmptyCoroutineContext

internal actual fun isCallerCancelled(): Boolean = false
