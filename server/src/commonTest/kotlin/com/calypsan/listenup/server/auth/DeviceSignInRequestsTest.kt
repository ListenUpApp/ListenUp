package com.calypsan.listenup.server.auth

import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.dto.auth.DeviceSignInStatus
import com.calypsan.listenup.api.dto.auth.DeviceSignInTicket
import com.calypsan.listenup.api.dto.auth.UserId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** A device's request to be signed in: what each of its two secrets can do, and when it ends. */
class DeviceSignInRequestsTest :
    FunSpec({
        test("an approved request is collected once, by the person who approved it") {
            runTest {
                val requests = DeviceSignInRequests(TickingClock())
                val ticket = requests.openOne()

                requests.decide(ticket.userCode, SIMON, approve = true) shouldBe true

                requests.collect(ticket.deviceSecret) shouldBe ApprovedDevice(SIMON, TV)
                requests.collect(ticket.deviceSecret).shouldBeNull()
            }
        }

        test("the code on the screen collects nothing") {
            runTest {
                val requests = DeviceSignInRequests(TickingClock())
                val ticket = requests.openOne()
                requests.decide(ticket.userCode, SIMON, approve = true)

                requests.collect(ticket.userCode).shouldBeNull()
                requests.collect(ticket.deviceSecret).shouldNotBeNull()
            }
        }

        test("nothing is collected before anybody has approved, nor after somebody declined") {
            runTest {
                val requests = DeviceSignInRequests(TickingClock())
                val ticket = requests.openOne()
                requests.collect(ticket.deviceSecret).shouldBeNull()

                requests.decide(ticket.userCode, SIMON, approve = false) shouldBe true

                requests.collect(ticket.deviceSecret).shouldBeNull()
            }
        }

        test("asking too early doesn't use the request up") {
            runTest {
                val requests = DeviceSignInRequests(TickingClock())
                val ticket = requests.openOne()
                requests.collect(ticket.deviceSecret).shouldBeNull()

                requests.decide(ticket.userCode, SIMON, approve = true)

                requests.collect(ticket.deviceSecret) shouldBe ApprovedDevice(SIMON, TV)
            }
        }

        test("a request is decided once: the second person to answer changes nothing") {
            runTest {
                val requests = DeviceSignInRequests(TickingClock())
                val ticket = requests.openOne()
                requests.decide(ticket.userCode, SIMON, approve = true)

                requests.decide(ticket.userCode, UserId("someone-else"), approve = true) shouldBe false
                requests.find(ticket.userCode).shouldBeNull()

                requests.collect(ticket.deviceSecret)?.userId shouldBe SIMON
            }
        }

        test("the code is found however it was typed, and says what is asking") {
            runTest {
                val requests = DeviceSignInRequests(TickingClock())
                val ticket = requests.open(TV, hasOthers = true).shouldNotBeNull()
                val typed = ticket.userCode.lowercase().let { "${it.take(4)} ${it.drop(4)}" }

                val details = requests.find(typed).shouldNotBeNull()

                details.device shouldBe TV
                details.hasOthers shouldBe true
                details.expiresAt shouldBe ticket.expiresAt
            }
        }

        test("nobody answers for ten minutes: the code is gone") {
            runTest {
                val clock = TickingClock()
                val requests = DeviceSignInRequests(clock)
                val ticket = requests.openOne()

                clock.now += 10.minutes

                requests.find(ticket.userCode).shouldBeNull()
                requests.decide(ticket.userCode, SIMON, approve = true) shouldBe false
            }
        }

        test("an approved request waits a minute to be collected, however late it was approved") {
            runTest {
                val clock = TickingClock()
                val requests = DeviceSignInRequests(clock)
                val late = requests.openOne()
                clock.now += 9.minutes + 50.seconds
                requests.decide(late.userCode, SIMON, approve = true)
                clock.now += 59.seconds
                requests.collect(late.deviceSecret).shouldNotBeNull()

                val slow = requests.openOne()
                requests.decide(slow.userCode, SIMON, approve = true)
                clock.now += 1.minutes
                requests.collect(slow.deviceSecret).shouldBeNull()
            }
        }

        test("a waiting device hears the answer, and that is the last it hears") {
            runTest {
                val requests = DeviceSignInRequests(TickingClock())
                for ([approve, answer] in [true to DeviceSignInStatus.APPROVED, false to DeviceSignInStatus.DECLINED]) {
                    val ticket = requests.openOne()
                    val heard = async { requests.observe(ticket.deviceSecret).toList() }
                    runCurrent()

                    requests.decide(ticket.userCode, SIMON, approve)

                    heard.await() shouldBe [DeviceSignInStatus.WAITING, answer]
                }
            }
        }

        test("a device that lost its connection hears an answer given meanwhile") {
            runTest {
                val requests = DeviceSignInRequests(TickingClock())
                val ticket = requests.openOne()
                requests.decide(ticket.userCode, SIMON, approve = false)

                requests.observe(ticket.deviceSecret).toList() shouldBe [DeviceSignInStatus.DECLINED]
            }
        }

        test("a waiting device is told when its code runs out") {
            runTest {
                val requests = DeviceSignInRequests(TickingClock())
                val ticket = requests.openOne()

                requests.observe(ticket.deviceSecret).toList() shouldBe
                    [DeviceSignInStatus.WAITING, DeviceSignInStatus.EXPIRED]
                testScheduler.currentTime shouldBe 10.minutes.inWholeMilliseconds
            }
        }

        test("an unknown secret is told that it has expired, and so is the code on the screen") {
            runTest {
                val requests = DeviceSignInRequests(TickingClock())
                val ticket = requests.openOne()

                requests.observe("no-such-secret").toList() shouldBe [DeviceSignInStatus.EXPIRED]
                requests.observe(ticket.userCode).toList() shouldBe [DeviceSignInStatus.EXPIRED]
            }
        }

        test("only so many requests are open at once, and one that ends makes room") {
            runTest {
                val clock = TickingClock()
                val requests = DeviceSignInRequests(clock, maxOpen = 2)
                requests.openOne()
                clock.now += 5.minutes
                requests.openOne()

                requests.open(TV, hasOthers = false).shouldBeNull()

                clock.now += 5.minutes
                requests.open(TV, hasOthers = false).shouldNotBeNull()
            }
        }

        test("a ticket that is logged doesn't give its secret away") {
            runTest {
                val ticket = DeviceSignInRequests(TickingClock()).openOne()

                ticket.toString() shouldNotContain ticket.deviceSecret
            }
        }
    })

private val SIMON = UserId("simon")
private val TV = DeviceInfo(deviceType = "tv", platform = "Android", deviceName = "Living Room TV")

private suspend fun DeviceSignInRequests.openOne(): DeviceSignInTicket = open(TV, hasOthers = false).shouldNotBeNull()

/** Stands still until told otherwise. */
private class TickingClock(
    var now: Instant = Instant.parse("2026-12-25T12:00:00Z"),
) : Clock {
    override fun now(): Instant = now
}
