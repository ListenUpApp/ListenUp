package com.calypsan.listenup.client.data.local.db

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.ThreadContextElement
import kotlin.coroutines.CoroutineContext

private val callingJob = ThreadLocal<Job?>()

internal actual val callerContext: CoroutineContext = CallingJob

internal actual fun isCallerCancelled(): Boolean = callingJob.get()?.isCancelled == true

/** Notes on each thread whose job runs there, as a driver is called without its coroutine. */
private data object CallingJob : ThreadContextElement<Job?>, CoroutineContext.Key<CallingJob> {
    override val key: CoroutineContext.Key<CallingJob> get() = this

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun updateThreadContext(context: CoroutineContext): Job? {
        val before = callingJob.get()
        val job = context[Job]
        // Room begins and ends a transaction on a job without a parent, which nobody can cancel. Its caller is still the
        // one from before.
        if (before == null || job?.parent != null) callingJob.set(job)
        return before
    }

    override fun restoreThreadContext(
        context: CoroutineContext,
        oldState: Job?,
    ) = callingJob.set(oldState)
}
