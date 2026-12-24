package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.test.fake.FakeUserRepository
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class MatchingServerTest :
    FunSpec({
        test("a client its server serves can use everything, before anything was asked") {
            runTest {
                val availabilities = ServerFeatureAvailabilities(MatchingServer, FakeUserRepository())

                ServerFeature.entries
                    .filterNot { feature ->
                        MatchingServer.supports(feature) &&
                            feature in MatchingServer.abilities() &&
                            availabilities.observe(feature).first() == FeatureAvailability.Available
                    }.shouldBeEmpty()
            }
        }
    })
