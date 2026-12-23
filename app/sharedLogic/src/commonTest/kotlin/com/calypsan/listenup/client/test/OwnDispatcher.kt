package com.calypsan.listenup.client.test

import com.calypsan.listenup.core.IODispatcher
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

/** The dispatcher this scope runs on: what a tracker in a test saves on, so that its saves keep the test's virtual time. */
internal val CoroutineScope.ownDispatcher: CoroutineDispatcher
    get() = coroutineContext[ContinuationInterceptor] as? CoroutineDispatcher ?: IODispatcher.limitedParallelism(1)
