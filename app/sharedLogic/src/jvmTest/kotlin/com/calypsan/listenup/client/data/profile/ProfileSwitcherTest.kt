package com.calypsan.listenup.client.data.profile

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.uuid.Uuid

private val ben = ProfileHome.Own(ProfileId("ben"))
private val cat = ProfileHome.Own(ProfileId("cat"))

class ProfileSwitcherTest :
    FunSpec({
        test("a switch puts the screens away, changes the graph, and shows the app again") {
            runTest {
                val app = App(this)

                app.switcher.switchTo(ben) shouldBe true

                app.steps shouldContainExactly ["leave", "close Original", "open ben", "enter"]
                app.registry.open() shouldBe ben
                app.switcher.switching.value shouldBe false
            }
        }

        test("two switches at once take turns, so two profiles are never open together") {
            runTest {
                val app = App(this)

                [async { app.switcher.switchTo(ben) }, async { app.switcher.switchTo(cat) }].awaitAll() shouldBe [true, true]

                app.steps shouldContainExactly
                    [
                        "leave", "close Original", "open ben", "enter",
                        "leave", "close ben", "open cat", "enter",
                    ]
            }
        }

        test("choosing the profile that is already open does nothing") {
            runTest {
                val app = App(this)

                app.switcher.switchTo(ProfileHome.Original) shouldBe true

                app.steps shouldContainExactly []
            }
        }

        test("the registry names the new profile only once it has opened") {
            runTest {
                val app = App(this)
                var namedWhileOpening: ProfileHome? = null
                app.onOpen = { namedWhileOpening = app.registry.open() }

                val _ = app.switcher.switchTo(ben)

                namedWhileOpening shouldBe ProfileHome.Original
            }
        }

        test("when the new profile won't open, the previous one comes back") {
            runTest {
                val app = App(this)
                app.onOpen = { if (it == ben) error("its database is broken") }

                app.switcher.switchTo(ben) shouldBe false

                app.steps shouldContainExactly
                    ["leave", "close Original", "open ben", "close ben", "open Original", "enter"]
                app.registry.open() shouldBe ProfileHome.Original
                app.switcher.switching.value shouldBe false
            }
        }

        test("when the new profile opens but can't be recorded, the previous one comes back") {
            runTest {
                val app = App(this)
                app.onOpen = { if (it == ben) app.registry.remove(ben) }

                app.switcher.switchTo(ben) shouldBe false

                app.steps shouldContainExactly
                    ["leave", "close Original", "open ben", "close ben", "open Original", "enter"]
                app.registry.open() shouldBe ProfileHome.Original
            }
        }

        test("when the open profile won't close, the failure stops the app and nothing else opens") {
            runTest {
                val app = App(this)
                app.onClose = { error("it would not close") }

                val asked = launch { val _ = app.switcher.switchTo(ben) }
                advanceUntilIdle()

                app.uncaught.single().message shouldBe "it would not close"
                app.steps shouldContainExactly ["leave", "close Original"]
                app.registry.open() shouldBe ProfileHome.Original
                asked.cancel()
            }
        }

        test("a timeout while opening counts as not opening") {
            runTest {
                val app = App(this)
                app.onOpen = { if (it == ben) withTimeout(10) { delay(1_000) } }

                app.switcher.switchTo(ben) shouldBe false

                app.steps.last() shouldBe "enter"
            }
        }

        test("the screen that asked can go away and the switch still finishes") {
            runTest {
                val app = App(this)
                val screen = launch { val _ = app.switcher.switchTo(ben) }
                app.onLeave = { screen.cancel() }

                advanceUntilIdle()

                app.steps.last() shouldBe "enter"
                app.registry.open() shouldBe ben
            }
        }

        test("when neither will open, the failure stops the app and the registry still names the previous one") {
            runTest {
                val app = App(this)
                app.onOpen = { error("the disk is gone") }

                val asked = launch { val _ = app.switcher.switchTo(ben) }
                advanceUntilIdle()

                app.uncaught.single().message shouldBe "the disk is gone"
                app.registry.open() shouldBe ProfileHome.Original
                asked.cancel()
            }
        }
    })

private val ProfileHome.name get() = if (this is ProfileHome.Own) id.value else "Original"

/** A process with three profiles, recording what a switch does to it. */
private class App(
    test: TestScope,
) : ProfileGraphs,
    ProfileUi {
    val steps = mutableListOf<String>()
    val uncaught = mutableListOf<Throwable>()
    var onOpen: suspend (ProfileHome) -> Unit = {}
    var onLeave: () -> Unit = {}
    var onClose: () -> Unit = {}
    private var current: ProfileHome? = ProfileHome.Original

    private val folder =
        Path(SystemTemporaryDirectory, "switcher-${Uuid.random()}").also { SystemFileSystem.createDirectories(it) }
    val registry =
        ProfileRegistry(folder).apply {
            add(ben)
            add(cat)
        }
    val switcher =
        ProfileSwitcher(
            registry = registry,
            graphs = this,
            ui = this,
            scope =
                CoroutineScope(
                    SupervisorJob() + StandardTestDispatcher(test.testScheduler) +
                        CoroutineExceptionHandler { _, e -> uncaught += e },
                ),
        )

    override suspend fun open(home: ProfileHome) {
        check(current == null) { "two profiles open at once" }
        current = home
        steps += "open ${home.name}"
        onOpen(home)
    }

    override suspend fun close() {
        steps += "close ${checkNotNull(current).name}"
        onClose()
        delay(5)
        current = null
    }

    override suspend fun leave() {
        steps += "leave"
        onLeave()
    }

    override suspend fun enter() {
        steps += "enter"
    }
}
