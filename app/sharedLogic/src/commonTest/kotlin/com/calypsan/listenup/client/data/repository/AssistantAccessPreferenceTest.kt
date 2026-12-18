package com.calypsan.listenup.client.data.repository

import app.cash.turbine.test
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import com.calypsan.listenup.core.SecureStorage
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/** The "Let assistants use ListenUp" switch as [SettingsRepositoryImpl] keeps it, over real (in-memory) storage. */
class AssistantAccessPreferenceTest :
    FunSpec({
        fun repository(
            storage: SecureStorage,
            authSession: AuthSession = FakeAuthSession(),
        ) = SettingsRepositoryImpl(storage, lazyOf(authSession), allowsFallback = { _, _ -> true })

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
    })
