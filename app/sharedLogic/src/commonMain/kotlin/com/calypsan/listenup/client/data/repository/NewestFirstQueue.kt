package com.calypsan.listenup.client.data.repository

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.atomicfu.locks.reentrantLock
import kotlinx.atomicfu.locks.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private val logger = KotlinLogging.logger {}

/**
 * Does what it is asked in the background, [atOnce] things at a time, the newest first: what somebody is looking at now
 * comes before what they have scrolled past. Everything asked for gets its turn in the end.
 *
 * [askLast] is for what nobody looks at yet.
 *
 * Something asked for again while it runs is not run twice, and while it waits it moves to the front.
 */
internal class NewestFirstQueue(
    private val scope: CoroutineScope,
    private val atOnce: Int,
) {
    // Never held across a suspension point.
    private val lock = reentrantLock()
    private val waiting = linkedMapOf<String, suspend () -> Unit>()
    private val afterAll = ArrayDeque<Pair<String, suspend () -> Unit>>()
    private val running = mutableSetOf<String>()
    private var workers = 0

    /** Runs [work] when its turn comes, and returns at once. [key] says what it is. */
    fun ask(
        key: String,
        work: suspend () -> Unit,
    ) {
        val needsWorker =
            lock.withLock {
                if (key in running) return
                waiting.remove(key)
                waiting[key] = work
                (workers < atOnce).also { if (it) workers++ }
            }
        if (needsWorker) scope.launch { workUntilEmpty() }
    }

    /**
     * Runs [work] once nothing asked for with [ask] waits any more, and returns when it is over, however it went. Whoever
     * stops waiting takes it back, unless it runs already.
     */
    suspend fun askLast(
        key: String,
        work: suspend () -> Unit,
    ) {
        val isOver = CompletableDeferred<Unit>()
        val heard: suspend () -> Unit = {
            try {
                work()
            } finally {
                val _ = isOver.complete(Unit)
            }
        }
        val errand = key to heard
        val needsWorker =
            lock.withLock {
                afterAll.addLast(errand)
                (workers < atOnce).also { if (it) workers++ }
            }
        if (needsWorker) scope.launch { workUntilEmpty() }
        try {
            isOver.await()
        } finally {
            lock.withLock { afterAll.remove(errand) }
        }
    }

    private suspend fun workUntilEmpty() {
        var isDone = false
        try {
            while (true) {
                val [key, work] = next() ?: break
                run(key, work)
            }
            isDone = true
        } finally {
            if (!isDone) lock.withLock { workers-- }
        }
    }

    /**
     * The newest that waits, or else what comes after all. With none left the worker counts as gone, so that whatever is
     * asked next starts another.
     */
    private fun next(): Pair<String, suspend () -> Unit>? =
        lock.withLock {
            val key = waiting.keys.lastOrNull()
            val work = key?.let(waiting::remove)
            val next = if (key == null || work == null) afterAll.removeFirstOrNull() else key to work
            if (next == null) workers-- else running += next.first
            next
        }

    /**
     * Runs [work] as a child of the worker. An HTTP client that is replaced cancels the requests it had, and that must
     * end the one piece of work and not the worker; only [scope] ending ends that.
     */
    private suspend fun run(
        key: String,
        work: suspend () -> Unit,
    ) {
        try {
            coroutineScope {
                val job = launch { attempt(key, work) }
                job.join()
                if (job.isCancelled) logger.warn { "Background work was cut off for $key; whoever asks next retries" }
            }
        } finally {
            lock.withLock { running -= key }
        }
    }

    private suspend fun attempt(
        key: String,
        work: suspend () -> Unit,
    ) {
        try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Background work failed for $key; whoever asks next retries" }
        }
    }
}
