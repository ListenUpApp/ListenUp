package com.calypsan.listenup.client.appfunctions

import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.assistant.AssistantPlayerConnection
import com.calypsan.listenup.client.testing.SlowStartRig
import com.calypsan.listenup.core.BookId
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class) // runCurrent
class SessionAssistantStarterTest :
    FunSpec({
        // CouldNotStart is what the assistant answers with "not playing" and a way to open ListenUp.
        test("a book the listener pauses before it plays is answered as not started") {
            runTest {
                val rig = SlowStartRig(this)
                try {
                    val starter =
                        SessionAssistantStarter(
                            connection = AssistantPlayerConnection(mock(), rig.session),
                            starter = rig.starter,
                            nameOf = { null },
                        )
                    runCurrent()
                    val answer = async(start = CoroutineStart.UNDISPATCHED) { starter.play(BookId("b1"), within = 10.seconds) }
                    runCurrent()
                    answer.isCompleted shouldBe false

                    rig.session.pause()

                    answer
                        .await()
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<PlaybackError.CouldNotStart>()
                } finally {
                    rig.close()
                }
            }
        }
    })
