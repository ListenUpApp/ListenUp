package com.calypsan.listenup.client.di

import app.cash.turbine.test
import com.calypsan.listenup.client.test.fake.FakeNetworkMonitor
import com.calypsan.listenup.client.test.fake.FakeServerReachability
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Which signals make the shared Hardcover watch try again at once: [connectionRegained]. */
@OptIn(ExperimentalCoroutinesApi::class)
class HardcoverConnectionRegainedTest :
    FunSpec({

        [true, false].forEach { online ->
            test("starting out with online = $online is no change") {
                runTest {
                    connectionRegained(FakeServerReachability(), FakeNetworkMonitor(online = online)).test {
                        runCurrent()
                        expectNoEvents()
                    }
                }
            }
        }

        test("the network coming back counts once, and its going away doesn't") {
            runTest {
                val network = FakeNetworkMonitor(online = true)
                connectionRegained(FakeServerReachability(), network).test {
                    network.onlineFlow.value = false
                    runCurrent()
                    expectNoEvents()

                    network.onlineFlow.value = true
                    awaitItem() shouldBe Unit
                    runCurrent()
                    expectNoEvents()
                }
            }
        }

        test("the live server connection coming back counts once, with the network there all along") {
            runTest {
                val reachability = FakeServerReachability()
                connectionRegained(reachability, FakeNetworkMonitor(online = true)).test {
                    reachability.regained.emit(Unit)
                    awaitItem() shouldBe Unit
                    runCurrent()
                    expectNoEvents()
                }
            }
        }
    })
