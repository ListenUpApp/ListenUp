package com.calypsan.listenup.core

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * In-memory fake that counts how often each key is read from the delegate, so tests can prove
 * the cache coalesces and absorbs reads. [read] yields before returning so concurrent callers
 * actually interleave — a missing cache or missing lock would show up as multiple delegate reads.
 */
private class CountingSecureStorage : SecureStorage {
    val store = mutableMapOf<String, String>()
    val readCounts = mutableMapOf<String, Int>()

    override suspend fun save(
        key: String,
        value: String,
    ) {
        store[key] = value
    }

    override suspend fun read(key: String): String? {
        readCounts[key] = (readCounts[key] ?: 0) + 1
        yield()
        return store[key]
    }

    override suspend fun delete(key: String) {
        store.remove(key)
    }

    override suspend fun clear() {
        store.clear()
    }
}

/**
 * A delegate that holds a value for [key] but cannot decrypt it for its first [failures] credential
 * reads — the Android Keystore blip. Its plain [read] folds that into `null`, exactly as the
 * Android actual does.
 */
private class FlakyCredentialStorage(
    private val key: String,
    private val value: String,
    private var failures: Int,
) : SecureStorage {
    override suspend fun save(
        key: String,
        value: String,
    ) = Unit

    override suspend fun read(key: String): String? =
        try {
            readCredential(key)
        } catch (_: SecureStorageUnavailableException) {
            null
        }

    override suspend fun readCredential(key: String): String? {
        if (key != this.key) return null
        if (failures > 0) {
            failures--
            throw SecureStorageUnavailableException(key)
        }
        return value
    }

    override suspend fun delete(key: String) = Unit

    override suspend fun clear() = Unit
}

/** A delegate whose saves fail while [out], recording the order in which values land. */
private class OutageStorage(
    var out: Boolean = false,
) : SecureStorage {
    val store = mutableMapOf<String, String>()
    val landed = mutableListOf<String>()
    var attempts = 0

    override suspend fun save(
        key: String,
        value: String,
    ) {
        attempts++
        if (out) throw SecureStorageUnavailableException(key)
        landed += value
        store[key] = value
    }

    override suspend fun read(key: String): String? = store[key]

    override suspend fun delete(key: String) {
        store.remove(key)
    }

    override suspend fun clear() = store.clear()
}

class CachingSecureStorageTest :
    FunSpec({

        test("readCredential passes an unreadable credential through as unavailable, not as absent") {
            runTest {
                val caching = CachingSecureStorage(FlakyCredentialStorage("refresh_token", "rt", failures = 1), backgroundScope)

                shouldThrow<SecureStorageUnavailableException> { caching.readCredential("refresh_token") }
            }
        }

        test("an unreadable credential is not cached — the next read reaches the delegate and succeeds") {
            runTest {
                val caching = CachingSecureStorage(FlakyCredentialStorage("refresh_token", "rt", failures = 1), backgroundScope)

                shouldThrow<SecureStorageUnavailableException> { caching.readCredential("refresh_token") }

                caching.readCredential("refresh_token") shouldBe "rt"
                caching.read("refresh_token") shouldBe "rt"
            }
        }

        test("readCredential serves a cached value without touching the delegate") {
            runTest {
                val delegate = CountingSecureStorage().apply { store["k"] = "v" }
                val caching = CachingSecureStorage(delegate, backgroundScope)

                caching.read("k") shouldBe "v"
                caching.readCredential("k") shouldBe "v"

                delegate.readCounts["k"] shouldBe 1
            }
        }

        test("concurrent misses coalesce into a single delegate read") {
            runTest {
                val delegate = CountingSecureStorage().apply { store["k"] = "v" }
                val caching = CachingSecureStorage(delegate, backgroundScope)

                val jobs = List(100) { launch { val _ = caching.read("k") } }
                jobs.joinAll()

                delegate.readCounts["k"] shouldBe 1
            }
        }

        test("a second read is served from cache without consulting the delegate") {
            runTest {
                val delegate = CountingSecureStorage().apply { store["k"] = "v" }
                val caching = CachingSecureStorage(delegate, backgroundScope)

                caching.read("k") shouldBe "v"
                caching.read("k") shouldBe "v"

                delegate.readCounts["k"] shouldBe 1
            }
        }

        test("save is write-through — a later read returns the new value with no delegate read") {
            runTest {
                val delegate = CountingSecureStorage().apply { store["k"] = "v1" }
                val caching = CachingSecureStorage(delegate, backgroundScope)

                caching.read("k") shouldBe "v1"
                caching.save("k", "v2")
                caching.read("k") shouldBe "v2"

                delegate.store["k"] shouldBe "v2"
                delegate.readCounts["k"] shouldBe 1
            }
        }

        test("delete invalidates the cache so the delegate is consulted again") {
            runTest {
                val delegate = CountingSecureStorage().apply { store["k"] = "v" }
                val caching = CachingSecureStorage(delegate, backgroundScope)

                caching.read("k") shouldBe "v"
                caching.delete("k")
                caching.read("k") shouldBe null

                delegate.readCounts["k"] shouldBe 2
            }
        }

        test("a null delegate read is not cached as a permanent miss") {
            runTest {
                val delegate = CountingSecureStorage()
                val caching = CachingSecureStorage(delegate, backgroundScope)

                caching.read("k") shouldBe null
                caching.save("k", "v")
                caching.read("k") shouldBe "v"
            }
        }

        test("a value saved during an outage is served from memory and lands on its own once the outage ends") {
            runTest {
                val delegate = OutageStorage().apply { store["refresh_token"] = "old" }
                val caching = CachingSecureStorage(delegate, backgroundScope)

                delegate.out = true
                caching.save("refresh_token", "rotated")
                caching.readCredential("refresh_token") shouldBe "rotated"
                caching.read("refresh_token") shouldBe "rotated"
                delay(10.minutes)
                delegate.store["refresh_token"] shouldBe "old"

                delegate.out = false
                delay(1.minutes)
                delegate.store["refresh_token"] shouldBe "rotated"
            }
        }

        test("held saves are retried less and less often, and not at all once written") {
            runTest {
                val delegate = OutageStorage(out = true)
                val caching = CachingSecureStorage(delegate, backgroundScope)

                caching.save("refresh_token", "rotated")
                delay(1.hours)
                (delegate.attempts in 55..70) shouldBe true

                delegate.out = false
                delay(1.minutes)
                val attempts = delegate.attempts
                delay(1.hours)
                delegate.attempts shouldBe attempts
            }
        }

        test("a second outage is retried too") {
            runTest {
                val delegate = OutageStorage()
                val caching = CachingSecureStorage(delegate, backgroundScope)

                for (value in ["first", "second"]) {
                    delegate.out = true
                    caching.save("refresh_token", value)
                    delegate.out = false
                    delay(1.minutes)
                    delegate.store["refresh_token"] shouldBe value
                }
            }
        }

        test("the next call that reaches the delegate writes what is held first, oldest first") {
            runTest {
                val delegate = OutageStorage(out = true)
                val caching = CachingSecureStorage(delegate, backgroundScope)
                caching.save("refresh_token", "refresh 1")
                caching.save("access_token", "access 1")
                caching.save("refresh_token", "refresh 2")

                delegate.out = false
                caching.save("access_token", "access 2")
                delegate.landed shouldBe ["refresh 1", "access 1", "refresh 2", "access 2"]

                delegate.out = true
                caching.save("user_id", "user")
                delegate.out = false
                caching.read("never_saved") shouldBe null
                delegate.landed.last() shouldBe "user"
            }
        }

        test("a sign-out during an outage drops the held value instead of writing it later") {
            runTest {
                val delegate = OutageStorage(out = true)
                val caching = CachingSecureStorage(delegate, backgroundScope)
                caching.save("refresh_token", "rotated")
                caching.save("user_id", "user")

                caching.delete("refresh_token")
                caching.read("refresh_token") shouldBe null

                delegate.out = false
                delay(5.minutes)
                delegate.landed shouldBe ["user"]
            }
        }

        test("clearing during an outage drops every held value") {
            runTest {
                val delegate = OutageStorage(out = true)
                val caching = CachingSecureStorage(delegate, backgroundScope)
                caching.save("refresh_token", "rotated")

                caching.clear()
                caching.read("refresh_token") shouldBe null

                delegate.out = false
                delay(5.minutes)
                delegate.landed shouldBe emptyList()
            }
        }

        test("a save that fails for any other reason still fails, and is not retried") {
            runTest {
                val failing =
                    object : SecureStorage by OutageStorage() {
                        var attempts = 0

                        override suspend fun save(
                            key: String,
                            value: String,
                        ) {
                            attempts++
                            error("disk full")
                        }
                    }
                val caching = CachingSecureStorage(failing, backgroundScope)

                shouldThrow<IllegalStateException> { caching.save("k", "v") }
                caching.read("k") shouldBe null
                delay(5.minutes)
                failing.attempts shouldBe 1
            }
        }
    })
