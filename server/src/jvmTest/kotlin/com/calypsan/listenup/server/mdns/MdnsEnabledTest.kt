package com.calypsan.listenup.server.mdns

import com.calypsan.listenup.server.SERVER_CONFIG_DEFAULTS
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.server.config.MapApplicationConfig

/** When a server announces itself on the network it runs on. */
class MdnsEnabledTest :
    FunSpec({
        test("a config that says nothing, as a test's own does, never announces on the real network") {
            MapApplicationConfig().mdnsEnabled() shouldBe false
        }

        test("a stock server announces itself, and LISTENUP_MDNS_ENABLED turns that off") {
            val entry = SERVER_CONFIG_DEFAULTS.single { it.key == "mdns.enabled" }

            entry.envVar shouldBe "LISTENUP_MDNS_ENABLED"
            MapApplicationConfig(entry.key to entry.default).mdnsEnabled() shouldBe true
            MapApplicationConfig(entry.key to "false").mdnsEnabled() shouldBe false
            MapApplicationConfig(entry.key to "False").mdnsEnabled() shouldBe false
        }

        test("an unreadable value leaves a server discoverable") {
            MapApplicationConfig("mdns.enabled" to "banana").mdnsEnabled() shouldBe true
        }
    })
