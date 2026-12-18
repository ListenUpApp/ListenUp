package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.client.playback.PlayerSessionRig
import com.calypsan.listenup.client.test.fake.FakePlaybackController
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class AssistantPlayerConnectionTest :
    FunSpec({
        test("holding the player connects it, and letting go releases exactly that hold") {
            runTest {
                withConnection { _, controller, connection ->
                    val hold = connection.hold()
                    controller.acquireCount shouldBe 1
                    controller.releaseCount shouldBe 0

                    hold.release()
                    hold.release()
                    controller.releaseCount shouldBe 1
                }
            }
        }

        test("a call cancelled while the player restores lets go of its hold") {
            runTest {
                withConnection(storedBookId = "b1") { rig, controller, connection ->
                    rig.withBook("b1")
                    rig.store.readSuspension = { CompletableDeferred<Unit>().await() }

                    val holding = async(start = CoroutineStart.UNDISPATCHED) { connection.hold() }
                    runCurrent()
                    controller.acquireCount shouldBe 1
                    holding.cancel()
                    runCurrent()

                    controller.releaseCount shouldBe 1
                }
            }
        }

        test("a restore that never ends still answers once the bound passes, with the hold kept for the caller") {
            runTest {
                withConnection(storedBookId = "b1") { rig, controller, connection ->
                    rig.store.readSuspension = { CompletableDeferred<Unit>().await() }

                    val holding = async(start = CoroutineStart.UNDISPATCHED) { connection.hold() }
                    advanceTimeBy(BOUND + 1.seconds)
                    holding.isCompleted shouldBe true
                    controller.releaseCount shouldBe 0
                    holding.await().release()
                }
            }
        }
    })

private val BOUND = 10.seconds

private suspend fun TestScope.withConnection(
    storedBookId: String? = null,
    body: suspend TestScope.(PlayerSessionRig, FakePlaybackController, AssistantPlayerConnection) -> Unit,
) {
    val rig = PlayerSessionRig(this, storedBookId = storedBookId)
    try {
        val controller = FakePlaybackController()
        body(rig, controller, AssistantPlayerConnection(controller = controller, session = rig.session, within = BOUND))
    } finally {
        rig.close()
    }
}
