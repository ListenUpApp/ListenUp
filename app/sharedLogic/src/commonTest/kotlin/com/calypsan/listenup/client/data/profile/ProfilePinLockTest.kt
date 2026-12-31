package com.calypsan.listenup.client.data.profile

import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.SecureStorageUnavailableException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException

private const val RIGHT = "4071"
private const val WRONG = "1111"

private val anna = ProfileHome.Own(ProfileId("anna"))
private val ben = ProfileHome.Own(ProfileId("ben"))

class ProfilePinLockTest :
    FunSpec({
        val record = newPinRecord(RIGHT)

        test("the right PIN opens it, and a wrong one says how many tries are left") {
            runTest {
                val lock = ProfilePinLock(InMemorySecureStorage()).apply { keep(record) }

                lock.tryPin(RIGHT) shouldBe PinAnswer.Right
                lock.tryPin(WRONG) shouldBe PinAnswer.Wrong(triesLeft = 2)
                lock.tryPin(WRONG) shouldBe PinAnswer.Wrong(triesLeft = 1)
            }
        }

        test("after three wrong tries not even the right PIN opens it") {
            runTest {
                val lock = ProfilePinLock(InMemorySecureStorage()).apply { keep(record) }

                repeat(2) { lock.tryPin(WRONG) }

                lock.tryPin(WRONG) shouldBe PinAnswer.PasswordNeeded
                lock.tryPin(RIGHT) shouldBe PinAnswer.PasswordNeeded
            }
        }

        test("it says that only the password helps before anyone types a PIN") {
            runTest {
                val storage = InMemorySecureStorage()
                val lock = ProfilePinLock(storage)
                lock.needsPassword() shouldBe false
                lock.keep(record)

                repeat(2) { lock.tryPin(WRONG) }
                lock.needsPassword() shouldBe false
                lock.tryPin(WRONG) shouldBe PinAnswer.PasswordNeeded
                ProfilePinLock(storage).needsPassword() shouldBe true

                lock.keep(newPinRecord("2222"))
                lock.needsPassword() shouldBe false
            }
        }

        test("wrong tries survive a restart, and the right PIN clears them") {
            runTest {
                val storage = InMemorySecureStorage()
                ProfilePinLock(storage).keep(record)
                repeat(2) { ProfilePinLock(storage).tryPin(WRONG) }

                ProfilePinLock(storage).tryPin(RIGHT) shouldBe PinAnswer.Right

                ProfilePinLock(storage).tryPin(WRONG) shouldBe PinAnswer.Wrong(triesLeft = 2)
            }
        }

        test("each try is written down before it is checked, so killing the app doesn't win a free one") {
            runTest {
                val storage = InMemorySecureStorage()
                ProfilePinLock(storage).keep(record)
                val diesAfterSaving =
                    object : SecureStorage by storage {
                        override suspend fun save(
                            key: String,
                            value: String,
                        ) {
                            storage.save(key, value)
                            throw IOException("killed")
                        }
                    }

                repeat(3) { shouldThrow<IOException> { ProfilePinLock(diesAfterSaving).tryPin(WRONG) } }

                ProfilePinLock(storage).tryPin(RIGHT) shouldBe PinAnswer.PasswordNeeded
            }
        }

        test("a new PIN starts with no wrong tries, and the same one again keeps them") {
            runTest {
                val lock = ProfilePinLock(InMemorySecureStorage()).apply { keep(record) }
                repeat(3) { lock.tryPin(WRONG) }

                lock.keep(record)
                lock.tryPin(RIGHT) shouldBe PinAnswer.PasswordNeeded

                lock.keep(newPinRecord("2222"))
                lock.tryPin("2222") shouldBe PinAnswer.Right
            }
        }

        test("storage that can't be read is not a profile without a PIN, and costs no try") {
            runTest {
                val storage = InMemorySecureStorage()
                ProfilePinLock(storage).keep(record)
                val unreadable =
                    object : SecureStorage by storage {
                        override suspend fun readCredential(key: String): String? = throw SecureStorageUnavailableException(key)
                    }

                ProfilePinLock(unreadable).tryPin(WRONG) shouldBe PinAnswer.CantTell

                ProfilePinLock(storage).tryPin(WRONG) shouldBe PinAnswer.Wrong(triesLeft = 2)
            }
        }

        test("a stored PIN or count that makes no sense stays locked") {
            runTest {
                val brokenRecord = InMemorySecureStorage().apply { save("pin_record", "{") }
                val brokenCount = InMemorySecureStorage()
                ProfilePinLock(brokenCount).keep(record)
                brokenCount.save("pin_wrong_tries", "many")

                ProfilePinLock(brokenRecord).tryPin(RIGHT) shouldBe PinAnswer.PasswordNeeded
                ProfilePinLock(brokenCount).tryPin(RIGHT) shouldBe PinAnswer.PasswordNeeded
            }
        }

        test("two people on one device have their own PIN and their own tries") {
            runTest {
                val device = InMemorySecureStorage()

                fun lockOf(home: ProfileHome) = ProfilePinLock(ProfileSecureStorage(device, home))
                lockOf(anna).keep(record)
                lockOf(ben).keep(newPinRecord("2222"))
                repeat(3) { lockOf(anna).tryPin(WRONG) }

                lockOf(anna).tryPin(RIGHT) shouldBe PinAnswer.PasswordNeeded
                lockOf(ben).tryPin(RIGHT) shouldBe PinAnswer.Wrong(triesLeft = 2)
                lockOf(ben).tryPin("2222") shouldBe PinAnswer.Right
                lockOf(ProfileHome.Original).tryPin(RIGHT) shouldBe PinAnswer.NoPin
            }
        }

        test("forgetting it leaves no PIN") {
            runTest {
                val lock = ProfilePinLock(InMemorySecureStorage()).apply { keep(record) }

                lock.forget()

                lock.tryPin(RIGHT) shouldBe PinAnswer.NoPin
            }
        }
    })
