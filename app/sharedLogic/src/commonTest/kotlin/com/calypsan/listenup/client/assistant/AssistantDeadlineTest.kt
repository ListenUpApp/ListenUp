package com.calypsan.listenup.client.assistant

import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.result.AppResult
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest

class AssistantDeadlineTest :
    FunSpec({
        test("a call has the start bound to wait in, less the answer's way back") {
            runTest {
                AssistantDeadline(testScheduler.timeSource).left shouldBe 13.seconds
            }
        }

        test("time the call spends waiting is time it no longer has, down to none") {
            runTest {
                val deadline = AssistantDeadline(testScheduler.timeSource)

                delay(10.seconds)
                deadline.left shouldBe 3.seconds

                delay(10.seconds)
                deadline.left shouldBe Duration.ZERO
            }
        }

        test("a sign-in decided within the call's time is the sign-in's own answer") {
            runTest {
                val deadline = AssistantDeadline(testScheduler.timeSource)
                val refused = AppResult.Failure(AuthError.SessionNotFound())

                signIn { AppResult.Success(UserId("me")) }.signedInWithin(deadline) shouldBe
                    AppResult.Success(UserId("me"))
                signIn { refused }.signedInWithin(deadline) shouldBe refused
            }
        }

        test("a sign-in still undecided when the call's time is spent is worth retrying, answered in time") {
            runTest {
                val deadline = AssistantDeadline(testScheduler.timeSource)

                val answer = signIn { awaitCancellation() }.signedInWithin(deadline)

                answer
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<AuthError.CredentialsUnavailable>()
                currentTime shouldBe 13.seconds.inWholeMilliseconds
            }
        }
    })

/** An [AssistantSignIn] that answers with [answer]. */
private fun signIn(answer: suspend () -> AppResult<UserId>): AssistantSignIn =
    object : AssistantSignIn {
        override suspend fun signedIn(): AppResult<UserId> = answer()
    }
