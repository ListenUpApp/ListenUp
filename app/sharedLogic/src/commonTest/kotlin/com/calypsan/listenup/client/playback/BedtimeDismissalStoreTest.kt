package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant

class BedtimeDismissalStoreTest :
    FunSpec({
        test("a dismissal is read back by a fresh store over the same storage") {
            runTest {
                val storage = InMemorySecureStorage()
                val until = Instant.parse("2026-12-15T07:00:00Z")
                BedtimeDismissalStore(storage).dismissUntil(until)
                BedtimeDismissalStore(storage).dismissedUntil() shouldBe until
            }
        }
        test("nothing stored, or garbage stored, reads as not dismissed") {
            runTest {
                val storage = InMemorySecureStorage()
                BedtimeDismissalStore(storage).dismissedUntil() shouldBe null
                storage.save("bedtime_dismissed_until", "not-a-number")
                BedtimeDismissalStore(storage).dismissedUntil() shouldBe null
            }
        }
    })
