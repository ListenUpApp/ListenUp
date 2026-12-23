package com.calypsan.listenup.client.data.profile

import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.SecureStorageUnavailableException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest

class ProfileSecureStorageTest :
    FunSpec({
        val anna = ProfileHome.Own(ProfileId("anna"))
        val ben = ProfileHome.Own(ProfileId("ben"))

        test("the original home reads and writes the keys that are already on the device") {
            runTest {
                val device = InMemorySecureStorage().apply { save("refresh_token", "today") }
                val original = ProfileSecureStorage(device, ProfileHome.Original)

                original.read("refresh_token") shouldBe "today"
                original.save("sort_books", "title:ascending")
                device.read("sort_books") shouldBe "title:ascending"
            }
        }

        test("one profile's sign-in is invisible to every other") {
            runTest {
                val device = InMemorySecureStorage()
                ProfileSecureStorage(device, ProfileHome.Original).save("refresh_token", "first")
                ProfileSecureStorage(device, anna).save("refresh_token", "anna")

                ProfileSecureStorage(device, ProfileHome.Original).read("refresh_token") shouldBe "first"
                ProfileSecureStorage(device, anna).readCredential("refresh_token") shouldBe "anna"
                ProfileSecureStorage(device, ben).readCredential("refresh_token") shouldBe null
            }
        }

        test("the server address is the same for everyone") {
            runTest {
                val device = InMemorySecureStorage()
                ProfileSecureStorage(device, anna).save("server_url", "https://books.example")

                ProfileSecureStorage(device, ben).read("server_url") shouldBe "https://books.example"
            }
        }

        test("a key nobody assigned stays with the profile that wrote it") {
            runTest {
                val device = InMemorySecureStorage()
                ProfileSecureStorage(device, anna).save("brand_new", "x")

                ProfileSecureStorage(device, ben).read("brand_new") shouldBe null
            }
        }

        test("deleting and clearing leave the other profiles signed in") {
            runTest {
                val device = InMemorySecureStorage()
                val annas = ProfileSecureStorage(device, anna)
                val bens = ProfileSecureStorage(device, ben)
                annas.save("refresh_token", "anna")
                annas.save("user_id", "u-anna")
                bens.save("refresh_token", "ben")

                annas.delete("refresh_token")
                annas.read("refresh_token") shouldBe null
                annas.clear()

                annas.read("user_id") shouldBe null
                bens.read("refresh_token") shouldBe "ben"
            }
        }

        test("a credential that can't be read right now is still reported, not taken for absent") {
            runTest {
                val outage =
                    object : SecureStorage by InMemorySecureStorage() {
                        override suspend fun readCredential(key: String): String? =
                            throw SecureStorageUnavailableException(key)
                    }

                shouldThrow<SecureStorageUnavailableException> {
                    ProfileSecureStorage(outage, anna).readCredential("refresh_token")
                }
            }
        }
    })
