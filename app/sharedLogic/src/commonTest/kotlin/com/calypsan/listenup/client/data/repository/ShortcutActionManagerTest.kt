package com.calypsan.listenup.client.data.repository

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class ShortcutActionManagerTest :
    FunSpec({

        test("an action offered while nothing shows the library is refused, and doesn't wait") {
            val manager = ShortcutActionManager()

            manager.offerToScreen(ShortcutAction.Search("holmes")) shouldBe false

            manager.pendingAction.value shouldBe null
        }

        test("an action offered while the library shows is handed over") {
            runTest {
                val manager = ShortcutActionManager()
                val screen = launch { manager.pendingAction.collect {} }
                runCurrent()

                manager.offerToScreen(ShortcutAction.Search("holmes")) shouldBe true

                manager.pendingAction.value shouldBe ShortcutAction.Search("holmes")
                screen.cancel()
            }
        }
    })
