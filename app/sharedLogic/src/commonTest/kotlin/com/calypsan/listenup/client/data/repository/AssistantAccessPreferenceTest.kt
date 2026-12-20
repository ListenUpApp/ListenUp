package com.calypsan.listenup.client.data.repository

import app.cash.turbine.test
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.SecureStorageUnavailableException
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/**
 * The "Let assistants use ListenUp" switch as [SettingsRepositoryImpl] keeps it, over real (in-memory) storage. It
 * belongs to the listener who turned it on: it reads on only while that listener is the one signed in.
 */
class AssistantAccessPreferenceTest :
    FunSpec({
        fun repository(
            storage: SecureStorage,
            auth: FakeAuthSession = FakeAuthSession(authState = signedIn("u1")),
        ) = SettingsRepositoryImpl(storage, lazyOf(auth), allowsFallback = { _, _ -> true })

        test("the switch is off until the listener turns it on") {
            runTest {
                repository(InMemorySecureStorage()).assistantAccessEnabled.first() shouldBe false
            }
        }

        test("turning it on reaches whoever is watching") {
            runTest {
                val settings = repository(InMemorySecureStorage())
                settings.assistantAccessEnabled.test {
                    awaitItem() shouldBe false
                    settings.setAssistantAccessEnabled(true)
                    awaitItem() shouldBe true
                }
            }
        }

        test("the choice is read back from storage on the next launch, before anything else sets it") {
            runTest {
                val storage = InMemorySecureStorage()
                repository(storage).setAssistantAccessEnabled(true)

                repository(storage).assistantAccessEnabled.first() shouldBe true
            }
        }

        test("turned off again, it stays off on the next launch") {
            runTest {
                val storage = InMemorySecureStorage()
                val settings = repository(storage)
                settings.setAssistantAccessEnabled(true)
                settings.setAssistantAccessEnabled(false)

                repository(storage).assistantAccessEnabled.first() shouldBe false
            }
        }

        test("signed out by a path that never touches the switch, then someone else signs in: it stays off for them") {
            runTest {
                val auth = FakeAuthSession(authState = signedIn("u1"))
                val settings = repository(InMemorySecureStorage(), auth)
                settings.assistantAccessEnabled.test {
                    awaitItem() shouldBe false
                    settings.setAssistantAccessEnabled(true)
                    awaitItem() shouldBe true

                    // Change server from the login screens clears credentials without a sign-out.
                    auth.authState.value = AuthState.NeedsLogin()
                    awaitItem() shouldBe false
                    auth.authState.value = signedIn("u2")
                    expectNoEvents()
                }
            }
        }

        test("someone else signing back in over a lapsed session does not inherit it") {
            runTest {
                val auth = FakeAuthSession(authState = signedIn("u1"))
                val settings = repository(InMemorySecureStorage(), auth)
                settings.setAssistantAccessEnabled(true)
                auth.authState.value = AuthState.SessionLapsed(UserId("u1"))
                auth.authState.value = signedIn("u2")

                settings.assistantAccessEnabled.first() shouldBe false
            }
        }

        test("the same listener signing back in after a lapse keeps it on throughout") {
            runTest {
                val auth = FakeAuthSession(authState = signedIn("u1"))
                val settings = repository(InMemorySecureStorage(), auth)
                settings.setAssistantAccessEnabled(true)
                settings.assistantAccessEnabled.test {
                    awaitItem() shouldBe true
                    auth.authState.value = AuthState.SessionLapsed(UserId("u1"))
                    auth.authState.value = signedIn("u1", session = "s2")
                    expectNoEvents()
                }
            }
        }

        test("nothing is answered while startup has not settled who is signed in") {
            runTest {
                val auth = FakeAuthSession(authState = signedIn("u1"))
                val storage = InMemorySecureStorage()
                repository(storage, auth).setAssistantAccessEnabled(true)
                auth.authState.value = AuthState.Initializing

                repository(storage, auth).assistantAccessEnabled.test {
                    expectNoEvents()
                    auth.authState.value = signedIn("u1")
                    awaitItem() shouldBe true
                }
            }
        }

        test("the sign-in screen an unreadable store fell back to never switches assistants off") {
            runTest {
                val auth = FakeAuthSession(authState = signedIn("u1"))
                val storage = InMemorySecureStorage()
                repository(storage, auth).setAssistantAccessEnabled(true)
                auth.authState.value = AuthState.CheckingServer

                repository(storage, auth).assistantAccessEnabled.test {
                    auth.authState.value = AuthState.NeedsLogin(storedSignInUnreadable = true)
                    expectNoEvents()
                    auth.authState.value = signedIn("u1")
                    awaitItem() shouldBe true
                }
            }
        }

        // Remembered as "nobody", the switch stayed off for the life of the process once storage was back.
        test("a choice that can't be read right now is not an answer, and is read again by whoever asks next") {
            runTest {
                val disk = InMemorySecureStorage()
                repository(disk).setAssistantAccessEnabled(true)
                var readable = false
                val storage =
                    object : SecureStorage by disk {
                        override suspend fun read(key: String): String? = if (readable) disk.read(key) else null

                        override suspend fun readCredential(key: String): String? =
                            if (readable) disk.read(key) else throw SecureStorageUnavailableException(key)
                    }
                val settings = repository(storage)

                settings.assistantAccessEnabled.test {
                    expectNoEvents()
                    readable = true
                    settings.assistantAccessEnabled.first() shouldBe true
                    awaitItem() shouldBe true
                }
            }
        }
    })

private fun signedIn(
    userId: String,
    session: String = "s1",
) = AuthState.Authenticated(UserId(userId), SessionId(session))
