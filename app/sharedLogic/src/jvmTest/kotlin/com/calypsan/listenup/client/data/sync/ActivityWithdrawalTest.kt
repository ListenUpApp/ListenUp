package com.calypsan.listenup.client.data.sync

import app.cash.turbine.test
import com.calypsan.listenup.api.dto.activity.ActivityType
import com.calypsan.listenup.client.data.sync.testing.withClientSyncEngineAgainstServer
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val FEED_LIMIT = 10

/**
 * The server takes back a "started again" once the jump that caused it is undone. The feed query is what the activity
 * screens of every platform read, so a row it drops is gone from an open screen.
 */
class ActivityWithdrawalTest :
    FunSpec({

        test("an announcement the server takes back leaves an open feed at once").config(timeout = 2.minutes) {
            withClientSyncEngineAgainstServer {
                engine.start(currentUserId = "u1")

                clientDatabase.activityDao().observeRecent(FEED_LIMIT).test(timeout = 30.seconds) {
                    awaitItem() shouldBe []
                    serverActivityRecorder.record(userId = "u1", type = ActivityType.USER_JOINED)
                    val announced = awaitItem().single().id

                    serverActivityRecorder.withdraw(announced)

                    awaitItem() shouldBe []
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }
    })
