package com.calypsan.listenup.client.navigation

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** Where a television shows the phone's bar for the player. */
class TvPlayerBarTest :
    FunSpec({
        test("no bar over the pages that let somebody in") {
            for (page in listOf(Login, ForgotPassword, LibrarySetup)) page.needsNoPlayerBar() shouldBe true
        }

        test("no bar over a television's own pages, which lead to the player themselves") {
            for (page in listOf(Shell, Settings, BookDetail("a"))) page.needsNoPlayerBar() shouldBe true
        }

        test("a phone's page keeps it") {
            Storage.needsNoPlayerBar() shouldBe false
        }
    })
