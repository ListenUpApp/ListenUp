package com.calypsan.listenup.core

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val logger = KotlinLogging.logger {}

private val FIRST_RETRY_DELAY = 1.seconds
private val LONGEST_RETRY_DELAY = 1.minutes

/**
 * A [SecureStorage] decorator that keeps an in-memory cache of decrypted values.
 *
 * **Why this exists.** On Android, [read] decrypts via the hardware-backed Android Keystore, which
 * has a small pool of concurrent operation slots. Screens such as the contributors page issue a
 * burst of concurrent `server_url` / `active_url` reads through the API client factory; without
 * coalescing, each one is a fresh `Cipher.doFinal`. The burst exhausts the slot pool, the Keystore
 * **prunes** in-flight operations, and the pruned ops surface as `IllegalBlockSizeException` — log
 * spam at best, a spurious "value unavailable" null at worst.
 *
 * This decorator fixes that structurally: the [Mutex] both **caches** the result (so repeat reads
 * never touch the Keystore) and **serializes** the underlying decrypt (so the slot pool can never
 * be flooded, even on the very first concurrent miss). Concurrent misses for the same key collapse
 * into a single delegate read; everyone else returns the cached plaintext.
 *
 * **Security is unchanged.** The cache holds secrets that are already resident in process memory
 * the moment they are decrypted for use — it changes nothing about at-rest encryption, which the
 * platform delegate still owns. Values live only for the process lifetime and are dropped on
 * [delete] / [clear]; the delegate remains the source of truth on disk.
 *
 * **A save outlives an outage.** When the delegate is unavailable, [save] keeps the value here, serves it
 * to every read, and writes it as soon as the delegate answers: before the next call that reaches the
 * delegate, and on a timer. A refresh token the server has already rotated would otherwise be lost, and the
 * old one works only for the server's short grace period. A process that dies first is left with what was
 * stored before, which is what that grace period is for.
 *
 * @param delegate the platform [SecureStorage] that performs the real encrypted I/O.
 * @param retryScope runs the timer; it must live as long as this storage.
 */
class CachingSecureStorage(
    private val delegate: SecureStorage,
    private val retryScope: CoroutineScope,
) : SecureStorage {
    private val cache = mutableMapOf<String, String>()
    private val mutex = Mutex()

    /**
     * Keys and values the delegate has not taken yet, oldest first. They are replayed in full and in order, because
     * callers rely on it: an access token stored ahead of the refresh token issued with it makes the server
     * revoke the session.
     */
    private val unwritten = ArrayDeque<Pair<String, String>>()
    private var retryScheduled = false

    /** Call under [mutex]. False when the delegate is unavailable; whatever it took is no longer pending. */
    private suspend fun writePending(): Boolean {
        try {
            while (unwritten.isNotEmpty()) {
                val [key, value] = unwritten.first()
                delegate.save(key, value)
                unwritten.removeFirst()
            }
        } catch (e: SecureStorageUnavailableException) {
            logger.warn(e) { "Secure storage is out; ${unwritten.size} write(s) held in memory" }
            return false
        }
        return true
    }

    /** Call under [mutex]. */
    private fun scheduleRetry() {
        if (retryScheduled) return
        retryScheduled = true
        retryScope.launch {
            var wait = FIRST_RETRY_DELAY
            do {
                delay(wait)
                wait = (wait * 2).coerceAtMost(LONGEST_RETRY_DELAY)
                val written = mutex.withLock { writePending().also { retryScheduled = !it } }
            } while (!written)
        }
    }

    /** Writes first, since a call that reaches the delegate anyway is a chance to find it back. */
    private suspend inline fun <T> afterPending(read: () -> T): T {
        val _ = writePending()
        return read()
    }

    override suspend fun save(
        key: String,
        value: String,
    ) {
        mutex.withLock {
            // Delegate write and cache update under ONE lock so concurrent writers can't land on disk in
            // one order and in the cache in another, leaving the cache disagreeing with the delegate
            // (C7 — a rotated token reverting under a racing write).
            unwritten += key to value
            try {
                if (!writePending()) scheduleRetry()
            } catch (e: Throwable) {
                unwritten.removeLast()
                throw e
            }
            cache[key] = value
        }
    }

    override suspend fun read(key: String): String? =
        mutex.withLock {
            cache[key] ?: afterPending { delegate.read(key) }?.also { cache[key] = it }
        }

    /**
     * Same cache and serialization as [read], but a delegate that could not read the value right
     * now surfaces as [SecureStorageUnavailableException] instead of a cached-looking `null`. The
     * failure caches nothing, so the next read goes back to the delegate.
     */
    override suspend fun readCredential(key: String): String? =
        mutex.withLock {
            cache[key] ?: afterPending { delegate.readCredential(key) }?.also { cache[key] = it }
        }

    override suspend fun delete(key: String) {
        mutex.withLock {
            // Dropped here first: a token held back by an outage must not be written after a sign-out.
            unwritten.removeAll { it.first == key }
            cache.remove(key)
            delegate.delete(key)
        }
    }

    override suspend fun clear() {
        mutex.withLock {
            unwritten.clear()
            cache.clear()
            delegate.clear()
        }
    }
}
