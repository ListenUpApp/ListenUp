package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.test.db.closeAfterCancelling
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.time.Duration.Companion.seconds

private val SIGNED_IN: AuthState = AuthState.Authenticated(UserId("u1"), SessionId("s1"))

/** What signing out and removing a profile ask before anything is lost: does the server have it all? */
class OutboxUnsentEditsTest :
    FunSpec({
        test("with nothing waiting there is nothing to lose, and the server isn't asked") {
            withEdits { edits ->
                edits.unsent.send() shouldBe true
                edits.sent.shouldBeEmpty()
            }
        }

        test("what is waiting is sent, however many edits one thing has") {
            withEdits { edits ->
                edits.enqueue("t1")
                edits.enqueue("t1")
                edits.enqueue("t2")

                edits.unsent.send() shouldBe true

                edits.sent.sorted() shouldContainExactly ["t1", "t1", "t2"]
            }
        }

        test("a finish that could still be taken back is saved first, and sent with the rest") {
            withEdits { edits ->
                edits.onSave = { edits.enqueue("finish") }

                edits.unsent.send() shouldBe true

                edits.sent shouldContainExactly ["finish"]
            }
        }

        test("a finish that can't be saved counts as unsent") {
            withEdits { edits ->
                edits.onSave = { error("the disk is full") }

                edits.unsent.send() shouldBe false
            }
        }

        test("an edit the app has given up counts as unsent, whatever else was sent") {
            withEdits { edits ->
                edits.enqueue("t1")
                edits.giveUpAll()
                edits.enqueue("t2")

                edits.unsent.send() shouldBe false

                edits.sent shouldContainExactly ["t2"]
            }
        }

        test("a server that never answers is waited for five seconds and no longer") {
            withEdits { edits ->
                edits.answer = { awaitCancellation() }
                edits.enqueue("t1")

                edits.unsent.send() shouldBe false

                edits.elapsed shouldBe 5.seconds.inWholeMilliseconds
            }
        }

        test("a place that never gets saved is waited for five seconds, and counts as unsent") {
            withEdits { edits ->
                edits.onSave = { awaitCancellation() }

                edits.unsent.send() shouldBe false

                edits.elapsed shouldBe 5.seconds.inWholeMilliseconds
                edits.sent.shouldBeEmpty()
            }
        }

        test("a slow save leaves the server the rest of the five seconds") {
            withEdits { edits ->
                edits.onSave = { delay(3.seconds) }
                edits.answer = { awaitCancellation() }
                edits.enqueue("t1")

                edits.unsent.send() shouldBe false

                edits.elapsed shouldBe 5.seconds.inWholeMilliseconds
            }
        }

        test("with the server away it doesn't wait, and doesn't try") {
            withEdits { edits ->
                edits.answer = { awaitCancellation() }
                edits.enqueue("t1")
                for (away in [ConnectionState.Disconnected("gone"), ConnectionState.Connecting]) {
                    edits.state.setConnection(away)
                    edits.unsent.send() shouldBe false
                }

                edits.elapsed shouldBe 0
                edits.sent.shouldBeEmpty()
            }
        }

        test("with a lapsed session it doesn't wait, and doesn't try") {
            withEdits { edits ->
                edits.enqueue("t1")
                edits.session.value = AuthState.SessionLapsed(UserId("u1"))

                edits.unsent.send() shouldBe false

                edits.sent.shouldBeEmpty()
            }
        }

        test("a profile opened only to be removed has asked no server yet, so it tries") {
            withEdits { edits ->
                edits.state.setRealtimeWanted(false)
                edits.state.setConnection(ConnectionState.Disconnected(null))
                edits.session.value = AuthState.Initializing
                edits.enqueue("t1")

                edits.unsent.send() shouldBe true
            }
        }
    })

/** The edits of a library that is open and connected. */
@OptIn(ExperimentalCoroutinesApi::class)
private class OpenLibraryEdits(
    private val test: TestScope,
    private val db: ListenUpDatabase,
) {
    val sent = mutableListOf<String>()
    var answer: suspend () -> AppResult<Unit> = { AppResult.Success(Unit) }
    var onSave: suspend () -> Unit = {}
    val session = MutableStateFlow(SIGNED_IN)
    val state =
        SyncEngineState().apply {
            setRealtimeWanted(true)
            setConnection(ConnectionState.Connected(null))
        }
    private val queue =
        PendingOperationQueue(
            dao = db.pendingOperationV2Dao(),
            sender = { op ->
                sent += op.entityId
                answer().also { if (it is AppResult.Failure) sent -= op.entityId }
            },
            nowMillis = { test.currentTime },
            transactionRunner = RoomTransactionRunner(db),
        )
    val unsent =
        OutboxUnsentEdits(
            queue = queue,
            edits = db.pendingOperationV2Dao(),
            state = state,
            authState = session,
            saveWhatIsHeld = { onSave() },
        )

    val elapsed get() = test.currentTime

    suspend fun enqueue(id: String) {
        queue.enqueue(
            channel = OutboxChannels.Tags,
            entityId = id,
            op = OpKind.Update,
            payload = "{}",
            ownerUserId = "u1",
        )
    }

    suspend fun giveUpAll() {
        val dao = db.pendingOperationV2Dao()
        dao.nextDispatchable().forEach { dao.update(it.copy(failureCount = MAX_RETRYABLE_ATTEMPTS + 1)) }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun withEdits(block: suspend (OpenLibraryEdits) -> Unit) =
    runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val db = createInMemoryTestDatabase(dispatcher)
        try {
            block(OpenLibraryEdits(this, db))
        } finally {
            db.closeAfterCancelling(CoroutineScope(SupervisorJob() + dispatcher))
        }
    }
