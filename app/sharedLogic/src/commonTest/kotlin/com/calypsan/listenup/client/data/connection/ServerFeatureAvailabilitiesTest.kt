package com.calypsan.listenup.client.data.connection

import app.cash.turbine.test
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.client.test.fake.FakeUserRepository
import com.calypsan.listenup.client.test.fake.serverRunning
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class ServerFeatureAvailabilitiesTest :
    FunSpec({
        val tooOld =
            FeatureAvailability.NeedsNewerServer(neededVersion = "0.9.21", serverVersion = "0.9.1", isAdmin = false)

        test("the option comes alive by itself when the server is updated") {
            runTest {
                val server = FakeServerSupport(serverRunning("0.9.1"))
                ServerFeatureAvailabilities(server, FakeUserRepository()).observe(ServerFeature.BEDTIME).test {
                    awaitItem() shouldBe tooOld
                    server.setServerAbilities(serverRunning("0.9.21"))
                    awaitItem() shouldBe FeatureAvailability.Available
                }
            }
        }

        test("an admin is told so, and a change of role is followed") {
            runTest {
                val users = FakeUserRepository(initialIsAdmin = true)
                val availabilities = ServerFeatureAvailabilities(FakeServerSupport(serverRunning("0.9.1")), users)
                availabilities.observe(ServerFeature.BEDTIME).test {
                    awaitItem() shouldBe tooOld.copy(isAdmin = true)
                    users.admin.value = false
                    awaitItem() shouldBe tooOld
                }
            }
        }

        test("a server that was never reached is not called too old") {
            runTest {
                ServerFeatureAvailabilities(FakeServerSupport(abilities = null), FakeUserRepository())
                    .observe(ServerFeature.BEDTIME)
                    .first() shouldBe FeatureAvailability.ServerUnknown
            }
        }

        test("a server that runs the needed version but doesn't list the option is not told to get that version") {
            runTest {
                val server = serverRunning("0.9.25").copy(features = setOf(ServerFeature.IMAGE_FRAMING.wireKey))
                ServerFeatureAvailabilities(FakeServerSupport(server), FakeUserRepository())
                    .observe(ServerFeature.BEDTIME)
                    .first() shouldBe tooOld.copy(neededVersion = null, serverVersion = "0.9.25")
            }
        }

        test("each option names the version it needs itself") {
            runTest {
                val availabilities = ServerFeatureAvailabilities(FakeServerSupport(serverRunning("0.9.1")), FakeUserRepository())
                [
                    ServerFeature.HOLD_NEW_BOOKS to "0.9.2",
                    ServerFeature.FINISH_DAY to "0.9.4",
                    ServerFeature.METADATA_REGION to "0.9.7",
                    ServerFeature.IMAGE_FRAMING to "0.9.9",
                ].forEach { [feature, version] ->
                    availabilities.observe(feature).first() shouldBe tooOld.copy(neededVersion = version)
                }
            }
        }
    })
