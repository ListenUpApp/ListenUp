package com.calypsan.listenup.client.domain.usecase.auth

import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.core.ServerUrl
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest

/**
 * Adopting a server is where the app learns whether it is the SAME server it already mirrors. A
 * different one must start from a clean local library: on 2026-09-15 a device switched servers
 * kept the old server's books, genres and sync cursors, the new server's events then failed on
 * foreign keys against the old rows, and the library showed "No audiobooks yet" over 13 books.
 */
class AdoptServerUseCaseTest :
    FunSpec({
        class Rig(
            previousId: String?,
            libraryFrom: String? = previousId,
        ) {
            val events = mutableListOf<String>()
            var connectedId: String? = previousId
            var libraryServerId: String? = libraryFrom
            var labelWhenForgotten: String? = null
            val config =
                mock<ServerConfig> {
                    everySuspend { getServerUrl() } returns ServerUrl("http://a.local:8080")
                    everySuspend { getRemoteUrl() } returns ServerUrl("https://books.example.com")
                    everySuspend { getConnectedServerId() } calls { connectedId }
                    everySuspend { getLibraryServerId() } calls { libraryServerId }
                    everySuspend { setServerUrl(any()) } calls { [url: ServerUrl] -> events += "url:${url.value}" }
                    everySuspend { updateLocalUrl(any()) } calls { [url: ServerUrl] -> events += "follow:${url.value}" }
                    everySuspend { setActiveUrl(any()) } returns Unit
                    everySuspend { setConnectedServerId(any()) } calls { [id: String?] ->
                        connectedId = id
                        events += "id:${id ?: "null"}"
                    }
                    everySuspend { forgetServerAddress() } calls {
                        labelWhenForgotten = libraryServerId
                        events += "forget-address"
                    }
                    everySuspend { setLibraryServerId(any()) } calls { [id: String] -> libraryServerId = id }
                }
            val adopt = AdoptServerUseCase(config, localSignOut = { events += "sign-out" })
        }

        test("a different server signs out locally BEFORE it is adopted") {
            runTest {
                val rig = Rig(previousId = "server-a")

                rig.adopt(url = "http://b.local:8080", instanceId = "server-b")

                rig.events shouldBe ["sign-out", "forget-address", "id:null", "url:http://b.local:8080", "id:server-b"]
            }
        }

        test("a move that was cut short forgot the connection, but a different server still starts clean") {
            runTest {
                // The library on the device still came from server A, and that decides, not the connection.
                val rig = Rig(previousId = null, libraryFrom = "server-a")

                rig.adopt(url = "http://b.local:8080", instanceId = "server-b")

                rig.events shouldBe ["sign-out", "forget-address", "id:null", "url:http://b.local:8080", "id:server-b"]
                rig.libraryServerId shouldBe "server-b"
            }
        }

        test("an install from before the library's origin was recorded falls back to the connection") {
            runTest {
                val rig = Rig(previousId = "server-a", libraryFrom = null)

                rig.adopt(url = "http://b.local:8080", instanceId = "server-b")

                rig.events.first() shouldBe "sign-out"
                rig.libraryServerId shouldBe "server-b"
            }
        }

        test("the same server at a new address keeps everything") {
            runTest {
                val rig = Rig(previousId = "server-a")

                rig.adopt(url = "http://10.0.0.9:8080", instanceId = "server-a")

                rig.events shouldBe ["follow:http://10.0.0.9:8080", "url:http://10.0.0.9:8080", "id:server-a"]
            }
        }

        test("a first connection has nothing to clear") {
            runTest {
                val rig = Rig(previousId = null)

                rig.adopt(url = "http://a.local:8080", instanceId = "server-a")

                rig.events shouldBe ["url:http://a.local:8080", "id:server-a"]
            }
        }

        test("an unidentified server is adopted without a wipe and without forgetting the old identity") {
            runTest {
                // An invite link whose server could not be verified: the claim must not be blocked,
                // and guessing "different" would wipe a library that may well be the same server.
                val rig = Rig(previousId = "server-a")

                rig.adopt(url = "http://a.local:8080", instanceId = null)

                rig.events shouldBe ["url:http://a.local:8080"]
                rig.connectedId shouldBe "server-a"
            }
        }
        test("what the library is labelled with changes before the address does") {
            runTest {
                var labelWhenAddressed: String? = null
                val rig = Rig(previousId = "server-a")
                everySuspend { rig.config.setServerUrl(any()) } calls { labelWhenAddressed = rig.libraryServerId }

                rig.adopt(url = "http://b.local:8080", instanceId = "server-b")

                labelWhenAddressed shouldBe "server-b"
            }
        }

        test("the old address is gone before the library is labelled as the new server's") {
            runTest {
                val rig = Rig(previousId = "server-a")

                rig.adopt(url = "http://b.local:8080", instanceId = "server-b")

                rig.labelWhenForgotten shouldBe "server-a"
            }
        }

        test("a different server at the address in use clears nothing, whichever address that is") {
            runTest {
                val atHome = "http://a.local:8080" to ["url:http://a.local:8080"]
                val outside = "https://books.example.com"
                for ([url, events] in [atHome, outside to ["follow:$outside", "url:$outside"]]) {
                    val rig = Rig(previousId = "server-a", libraryFrom = null)

                    rig.adopt(url = url, instanceId = "server-b")

                    rig.events shouldBe events
                    rig.connectedId shouldBe "server-a"
                    rig.libraryServerId shouldBe "server-a"
                }
            }
        }

        test("a library from before its origin was recorded is labelled, and one with a label is left alone") {
            runTest {
                val unlabelled = Rig(previousId = "server-a", libraryFrom = null)
                unlabelled.adopt.labelLibrary()
                unlabelled.libraryServerId shouldBe "server-a"

                val another = Rig(previousId = "server-b", libraryFrom = "server-a")
                another.adopt.labelLibrary()
                another.libraryServerId shouldBe "server-a"

                (unlabelled.events + another.events) shouldBe []
            }
        }

        test("an adoption that was cut short starts clean again, whichever server comes next") {
            runTest {
                for (next in ["server-a", "server-b"]) {
                    val rig = Rig(previousId = "server-a", libraryFrom = "server-b")

                    rig.adopt(url = "http://next.local:8080", instanceId = next)

                    rig.events.first() shouldBe "sign-out"
                }
            }
        }
    })
