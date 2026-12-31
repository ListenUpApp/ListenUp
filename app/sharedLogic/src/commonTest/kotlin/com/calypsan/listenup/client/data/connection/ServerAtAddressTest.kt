package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.client.data.repository.SettingsRepositoryImpl
import com.calypsan.listenup.client.test.fake.AnsweringServer
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest

class ServerAtAddressTest :
    FunSpec({
        test("a server is the library's own, another, or doesn't say") {
            runTest {
                val storage = InMemorySecureStorage().apply { save("server_url", "http://192.168.1.10:8080") }
                val settings =
                    SettingsRepositoryImpl(storage, lazyOf(FakeAuthSession()), allowsFallback = { _, _ -> true })
                val server = AnsweringServer().apply { instanceId = "server-a" }
                val here = ServerAtAddress(settings, server)

                // Nothing says where the library came from, so there is nothing to tell apart.
                here.ask() shouldBe ServerHere.Own

                settings.setLibraryServerId("server-a")
                here.ask() shouldBe ServerHere.Own

                server.instanceId = "server-b"
                here.ask() shouldBe ServerHere.Another("server-b")

                server.isUp = false
                here.ask() shouldBe ServerHere.Unknown
            }
        }
    })
