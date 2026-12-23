package com.calypsan.listenup.api

import com.calypsan.listenup.api.dto.ServerInfo
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

class ServerFeatureContractTest :
    FunSpec({
        val info =
            ServerInfo(name = "ListenUp", version = "0.9.21", apiVersion = "v1", setupRequired = false, instanceId = "i")

        test("a server from before features were advertised reads as advertising none") {
            val old = """{"name":"ListenUp","version":"0.9.21","apiVersion":"v1","setupRequired":false,"instanceId":"i"}"""

            contractJson.decodeFromString(ServerInfo.serializer(), old) shouldBe info
        }

        test("features are always on the wire, and survive it, unknown keys too") {
            contractJson.encodeToString(ServerInfo.serializer(), info) shouldContain "\"features\":[]"

            val newer = info.copy(features = ["bedtime", "fromTheFuture"])
            val sent = contractJson.encodeToString(ServerInfo.serializer(), newer)
            contractJson.decodeFromString(ServerInfo.serializer(), sent) shouldBe newer
        }
    })
