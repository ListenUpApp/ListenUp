package com.calypsan.listenup.client.data.local.db

import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

internal actual suspend fun ListenUpDatabase.readsApart(): Boolean = false

internal actual val callerContext: CoroutineContext = EmptyCoroutineContext

internal actual fun isCallerCancelled(): Boolean = false
