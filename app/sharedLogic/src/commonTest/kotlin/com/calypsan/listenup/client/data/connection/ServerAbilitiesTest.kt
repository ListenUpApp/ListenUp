package com.calypsan.listenup.client.data.connection

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.domain.version.Semver
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

class ServerAbilitiesTest :
    FunSpec({
        fun server(
            version: String,
            vararg features: String,
        ) = ServerAbilities(instanceId = "server-1", version = version, features = features.toSet())

        test("a server too old to advertise supports what its release has, and nothing later") {
            [
                "0.9.20" to false,
                "0.9.21" to true,
                "0.10.0" to true,
                "1.0.0" to true,
                "0.8.99" to false,
                "not a version" to false,
            ].forEach { [version, supported] -> (ServerFeature.BEDTIME in server(version)) shouldBe supported }
        }

        test("an advertised feature is supported whatever the version says") {
            (ServerFeature.BEDTIME in server("0.9.20", "bedtime")) shouldBe true
        }

        test("a key this build doesn't know changes nothing") {
            (ServerFeature.BEDTIME in server("0.9.20", "fromTheFuture")) shouldBe false
        }

        test("every feature's first version can be compared") {
            ServerFeature.entries
                .filter { feature -> feature.since?.let { Semver.parseOrNull(it) == null } == true }
                .shouldBeEmpty()
        }
    })
