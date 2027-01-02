package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.test.fake.FakeUserRepository
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** An admin took the permission to make reading orders away while the maker had their order open. */
class PermissionRefusalWatcherTest :
    FunSpec({
        test("an edit the reader may not make any more is told once, and what they may do is asked for again") {
            // The second is what older servers answer.
            for (refusal in [AuthError.PermissionDenied(), ReadingOrderError.Forbidden()]) {
                watching(refusal) { refreshes, told ->
                    told shouldBe [refusal]
                    refreshes shouldBe 1
                }
            }
        }

        test("an edit refused for another reason stays with the notice of changes that didn't save") {
            watching(ReadingOrderError.InvalidInput()) { refreshes, told ->
                told shouldBe []
                refreshes shouldBe 0
            }
        }
    })

/** Two edits of one order go out together, both answered with [refusal]. */
private fun watching(
    refusal: AppError,
    then: (refreshes: Int, told: List<AppError>) -> Unit,
) = withOrderRig { rig ->
    rig.server.orders += "ro"
    ["p1", "p2"].forEach { story ->
        rig.server.entryFailures["add part $story"] = refusal
        rig.addPart(story, "ro")
    }
    var refreshes = 0
    val users =
        object : UserRepository by FakeUserRepository() {
            override suspend fun refreshCurrentUser() = null.also { refreshes++ }
        }
    val told = mutableListOf<AppError>()
    val bus = ErrorBus()
    val _ = rig.queue.drain()

    val app = CoroutineScope(Dispatchers.Unconfined)
    val _ = app.launch { bus.errors.collect { told += it } }
    val _ = PermissionRefusalWatcher(rig.queue, users, bus, app).start()
    app.cancel()

    then(refreshes, told)
}
