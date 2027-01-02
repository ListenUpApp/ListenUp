package com.calypsan.listenup.client.data.profile

import com.calypsan.listenup.api.error.AuthError
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.files.SystemFileSystem
import kotlin.time.Duration.Companion.seconds

class SharedDeviceTest :
    FunSpec({
        context("the profile list") {
            test("going to it closes the library, and a restart shows it again") {
                runTest {
                    val app = FakeDevice(this).shared()

                    app.device.showList() shouldBe DeviceAnswer.Done

                    app.steps shouldContainExactly ["leave", "close anna", "enter List"]
                    app.device.stage.value shouldBe DeviceStage.List
                    app.registry.atStart() shouldBe null
                }
            }

            test("it knows who was just listening by name") {
                runTest {
                    val app = FakeDevice(this)

                    app.device.showList()

                    app.registry
                        .profiles()
                        .single()
                        .person shouldBe annaHerself
                }
            }

            test("a library that can't say who was listening closes all the same") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.accounts.getValue("anna").onPerson = { awaitCancellation() }

                    withTimeoutOrNull(5.seconds) { app.device.showList() } shouldBe DeviceAnswer.Done

                    app.steps shouldContainExactly ["leave", "close anna", "enter List"]
                }
            }

            test("the right PIN opens a library, and only then") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.showList()
                    app.steps.clear()

                    app.device.open(bensHome, "1111") shouldBe DeviceAnswer.WrongPin(triesLeft = 2)
                    app.steps.shouldBeEmpty()

                    app.device.open(bensHome, DEVICE_PIN) shouldBe DeviceAnswer.Done
                    app.steps shouldContainExactly ["open ben", "enter Library"]
                    app.device.stage.value shouldBe DeviceStage.Library(bensHome)
                }
            }

            test("with no PIN on this device a profile asks for the password, and never just opens") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.lock(bensHome).forget()
                    app.device.showList()

                    app.device.open(bensHome, DEVICE_PIN) shouldBe DeviceAnswer.PinNeeded(bensHome)
                    app.current shouldBe null
                }
            }

            test("while secure storage is away nothing opens") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.showList()
                    app.storage.isUnavailable = true

                    app.device.open(bensHome, DEVICE_PIN) shouldBe DeviceAnswer.CantTell
                    app.current shouldBe null
                }
            }

            test("nobody's profile opens while someone's library is on screen") {
                runTest {
                    val app = FakeDevice(this).shared()

                    app.device.open(bensHome, DEVICE_PIN) shouldBe DeviceAnswer.NotNow
                    app.steps.shouldBeEmpty()
                }
            }

            test("two people tapping at once never have two libraries open") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.showList()

                    [async { app.device.open(bensHome, DEVICE_PIN) }, async { app.device.open(annasHome, DEVICE_PIN) }].awaitAll() shouldBe
                        [DeviceAnswer.Done, DeviceAnswer.NotNow]
                }
            }
        }

        context("something that fails halfway") {
            [IllegalStateException("its database broke"), CancellationException("its database went away")].forEach { failure ->
                test("closing a library ends at the list, and the next one opens: ${failure.message.orEmpty()}") {
                    runTest {
                        val app = FakeDevice(this).shared()
                        app.accounts.getValue("anna").onPerson = { throw failure }

                        app.device.showList() shouldBe DeviceAnswer.WontOpen
                        app.device.stage.value shouldBe DeviceStage.List
                        app.current shouldBe null
                        app.device.open(bensHome, DEVICE_PIN) shouldBe DeviceAnswer.Done
                        app.uncaught.shouldBeEmpty()
                    }
                }
            }

            test("a password that can't be tried leaves nobody's profile open behind the list") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.showList()
                    app.accounts.getValue("ben").onPerson = { error("its database is broken") }

                    app.device.openWithPassword(bensHome, DEVICE_PASSWORD) shouldBe DeviceAnswer.WontOpen
                    app.current shouldBe null
                    app.device.open(annasHome, DEVICE_PIN) shouldBe DeviceAnswer.Done
                }
            }

            test("signing out the only one, whom the list doesn't know, leads back to their library") {
                runTest {
                    val app = FakeDevice(this)
                    app.accounts.getValue("anna").onSignOut = { error("the tokens stay") }

                    app.device.signOut() shouldBe DeviceAnswer.WontOpen
                    app.steps shouldContainExactly ["leave", "close anna", "open anna", "enter Library"]
                }
            }

            test("someone whose adding can't be undone in order leaves nothing behind") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.startAdding() shouldBe DeviceAnswer.Done
                    val joining = app.registry.joining().shouldNotBeNull()
                    app.signsIn(cat).onSignOut = { error("the tokens stay") }

                    app.device.cancelSignIn() shouldBe DeviceAnswer.WontOpen
                    app.device.stage.value shouldBe DeviceStage.List
                    app.registry.joining() shouldBe null
                    SystemFileSystem.exists(profileFolder(app.folder, joining)) shouldBe false
                }
            }

            test("a sign-out that can't delete everything is no way around the PIN of whoever is left") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.showList()
                    app.device.open(bensHome, DEVICE_PIN) shouldBe DeviceAnswer.Done
                    app.cantErase(bensHome)

                    app.device.signOut() shouldBe DeviceAnswer.WontOpen

                    app.registry.profiles().map { it.home } shouldContainExactly [annasHome]
                    app.device.stage.value shouldBe DeviceStage.List
                    app.device.openOnlyPerson(annasHome) shouldBe DeviceAnswer.NotNow
                    val restarted = app.restarted()
                    restarted.device.stage.value shouldBe DeviceStage.List
                    restarted.device.openOnlyPerson(annasHome) shouldBe DeviceAnswer.NotNow
                    restarted.device.open(annasHome, DEVICE_PIN) shouldBe DeviceAnswer.Done
                }
            }

            test("whoever is left after it without a PIN gets in with their password") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.showList()
                    app.device.open(bensHome, DEVICE_PIN)
                    app.lock(annasHome).forget()
                    app.cantErase(bensHome)
                    app.device.signOut() shouldBe DeviceAnswer.WontOpen

                    app.device.openWithPassword(annasHome, DEVICE_PASSWORD) shouldBe DeviceAnswer.Done
                    app.device.choosePin("2580") shouldBe DeviceAnswer.Done
                    app.device.stage.value shouldBe DeviceStage.Library(annasHome)
                }
            }

            test("an adding that can't be undone doesn't let anyone past the PIN of someone the list can't name") {
                runTest {
                    val app = FakeDevice(this)
                    app.lock(annasHome).keep(newPinRecord(DEVICE_PIN))
                    // Too busy to say who was listening.
                    app.accounts.getValue("anna").onPerson = { awaitCancellation() }
                    app.device.startAdding() shouldBe DeviceAnswer.Done
                    app.listed(annasHome).person shouldBe null
                    app.signsIn(cat).onSignOut = { error("the tokens stay") }

                    app.device.cancelSignIn() shouldBe DeviceAnswer.WontOpen

                    app.device.stage.value shouldBe DeviceStage.List
                    app.current shouldBe null
                    app.device.openOnlyPerson(annasHome) shouldBe DeviceAnswer.NotNow
                    app.device.open(annasHome, DEVICE_PIN) shouldBe DeviceAnswer.Done
                }
            }

            test("nor does a removal, and they get in with their PIN or, having lost it, their password") {
                for (hasPin in [true, false]) {
                    runTest {
                        val app = FakeDevice(this, opensAtStart = null).shared()
                        if (!hasPin) app.lock(annasHome).forget()
                        app.listed(annasHome).person shouldBe null
                        app.cantErase(bensHome)

                        app.device.remove(bensHome) shouldBe DeviceAnswer.WontOpen

                        app.registry.profiles().map { it.home } shouldContainExactly [annasHome]
                        app.device.stage.value shouldBe DeviceStage.List
                        app.current shouldBe null
                        app.device.openOnlyPerson(annasHome) shouldBe DeviceAnswer.NotNow
                        if (hasPin) {
                            app.device.open(annasHome, DEVICE_PIN) shouldBe DeviceAnswer.Done
                        } else {
                            app.device.openWithPassword(annasHome, DEVICE_PASSWORD) shouldBe DeviceAnswer.Done
                            app.device.choosePin("2580") shouldBe DeviceAnswer.Done
                        }
                        app.device.stage.value shouldBe DeviceStage.Library(annasHome)
                    }
                }
            }

            test("whoever asked may go, and it is done all the same") {
                runTest {
                    val app = FakeDevice(this).shared()
                    val asked = launch { val _ = app.device.showList() }
                    app.onClose = { asked.cancel() }

                    asked.join()
                    asked.isCancelled shouldBe true
                    advanceUntilIdle()
                    app.device.stage.value shouldBe DeviceStage.List
                }
            }
        }

        context("a profile that fails") {
            test("won't open: the list shows, the others work, and trying again may succeed") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.showList()
                    app.onOpen = { if (it == bensHome) error("its database is broken") }

                    app.device.open(bensHome, DEVICE_PIN) shouldBe DeviceAnswer.WontOpen
                    app.current shouldBe null
                    app.device.stage.value shouldBe DeviceStage.List
                    app.listed(bensHome).isBroken shouldBe false

                    app.device.open(bensHome, DEVICE_PIN) shouldBe DeviceAnswer.WontOpen
                    app.listed(bensHome).isBroken shouldBe true

                    app.device.open(annasHome, DEVICE_PIN) shouldBe DeviceAnswer.Done
                    app.device.showList()
                    app.onOpen = {}
                    app.device.open(bensHome, DEVICE_PIN) shouldBe DeviceAnswer.Done
                    app.listed(bensHome).isBroken shouldBe false
                }
            }

            test("a timeout while opening counts as not opening") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.showList()
                    app.onOpen = { withTimeout(10) { delay(1_000) } }

                    app.device.open(bensHome, DEVICE_PIN) shouldBe DeviceAnswer.WontOpen
                }
            }

            test("won't close: the app stops and nothing else opens") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.onClose = { error("it would not close") }

                    shouldThrow<IllegalStateException> { app.device.showList() }

                    app.uncaught.single().message shouldBe "it would not close"
                    // Tried again before giving up.
                    app.steps shouldContainExactly ["leave", "close anna", "close anna"]
                }
            }

            test("a close that fails as a cancellation stops the app too") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.onClose = { throw CancellationException("it would not close") }

                    shouldThrow<IllegalStateException> { app.device.showList() }

                    app.uncaught shouldHaveSize 1
                }
            }

            test("screens that won't go: the app stops, and the library isn't closed under them") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.onLeave = { throw CancellationException("they would not go") }

                    shouldThrow<IllegalStateException> { app.device.showList() }

                    app.uncaught shouldHaveSize 1
                    app.steps shouldContainExactly ["leave"]
                }
            }

            test("its owner signing in again takes its place in the list, not a second one") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.showList()
                    app.onOpen = { if (it == bensHome) error("its database is broken") }
                    repeat(2) { app.device.open(bensHome, DEVICE_PIN) }

                    app.device.startAdding() shouldBe DeviceAnswer.Done
                    app.signsIn(benHimself, accountPin = DEVICE_PIN)
                    app.device.finishSignIn() shouldBe DeviceAnswer.Done

                    app.registry.profiles().map { it.person?.name } shouldContainExactly ["Anna", "Ben"]
                    app.registry.profiles().map { it.home } shouldNotContain bensHome
                }
            }
        }

        context("a forgotten PIN") {
            test("the account's password and a new PIN open the profile") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.showList()
                    repeat(3) { app.device.open(bensHome, "1111") }
                    app.device.open(bensHome, DEVICE_PIN) shouldBe DeviceAnswer.PasswordNeeded

                    app.device.openWithPassword(bensHome, DEVICE_PASSWORD) shouldBe DeviceAnswer.Done
                    app.device.stage.value shouldBe DeviceStage.SigningIn(bensHome)
                    app.registry.atStart() shouldBe null
                    app.device.choosePin("2222") shouldBe DeviceAnswer.Done

                    app.device.stage.value shouldBe DeviceStage.Library(bensHome)
                    app.device.showList()
                    app.device.open(bensHome, "2222") shouldBe DeviceAnswer.Done
                }
            }

            test("a wrong password opens nothing, and says why") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.showList()

                    app.device
                        .openWithPassword(bensHome, "wrong-pass")
                        .shouldBeInstanceOf<DeviceAnswer.Failed>()
                        .error
                        .shouldBeInstanceOf<AuthError.InvalidCredentials>()
                    app.current shouldBe null
                    app.device.stage.value shouldBe DeviceStage.List
                }
            }

            test("a password from someone who gave up proves nothing for the next one") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.showList()
                    app.device.openWithPassword(bensHome, DEVICE_PASSWORD)
                    app.device.cancelSignIn()
                    app.device.startAdding()
                    app.signsIn(cat).typedPassword = null

                    app.device.choosePin("2222").shouldBeInstanceOf<DeviceAnswer.PasswordNeeded>()
                }
            }

            test("the password alone is not enough: going on without a new PIN is refused") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.showList()
                    app.device.openWithPassword(bensHome, DEVICE_PASSWORD)

                    app.device.finishSignIn() shouldBe DeviceAnswer.PinNeeded(bensHome)
                    app.device.cancelSignIn() shouldBe DeviceAnswer.Done

                    app.current shouldBe null
                    app.registry.profiles().size shouldBe 2
                    app.accounts.getValue("ben").signedOut shouldBe false
                }
            }
        }

        context("adding someone") {
            test("whoever is here needs a PIN first, and nothing closes until they have one") {
                runTest {
                    val app = FakeDevice(this)

                    app.device.startAdding() shouldBe DeviceAnswer.PinNeeded(annasHome)
                    app.steps.shouldBeEmpty()
                }
            }

            test("a PIN made on another device counts") {
                runTest {
                    val app = FakeDevice(this)
                    app.accounts.getValue("anna").accountPin = DEVICE_PIN

                    app.device.startAdding() shouldBe DeviceAnswer.Done
                }
            }

            test("the new person signs in, makes a PIN and lands in their own library") {
                runTest {
                    val app = FakeDevice(this).shared()

                    app.device.startAdding() shouldBe DeviceAnswer.Done
                    app.device.stage.value
                        .shouldBeInstanceOf<DeviceStage.SigningIn>()
                    app.steps shouldNotContain "enter Library"
                    app.device.finishSignIn() shouldBe DeviceAnswer.NotNow

                    app.signsIn(cat)
                    app.device.finishSignIn().shouldBeInstanceOf<DeviceAnswer.PinNeeded>()
                    app.registry.profiles().size shouldBe 2
                    app.device.choosePin("2222") shouldBe DeviceAnswer.Done

                    app.registry.profiles().map { it.person?.name } shouldContainExactly ["Anna", "Ben", "Cat"]
                    app.device.stage.value shouldBe DeviceStage.Library(app.registry.last())
                    app.registry.atStart() shouldBe null
                }
            }

            test("the new person starts on the server the last library was on, even after a restart") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.accounts.getValue("anna").onServer = homeServer
                    app.device.showList()

                    val restarted = app.restarted()
                    restarted.device.server() shouldBe homeServer
                    restarted.device.startAdding() shouldBe DeviceAnswer.Done

                    restarted.account().server() shouldBe homeServer
                }
            }

            test("the new person starts where the device has moved, though the app stopped before the list heard of it") {
                runTest {
                    val moved = homeServer.copy(url = "http://192.168.1.99:8080", instanceId = "i-2")
                    val app = FakeDevice(this).shared()
                    app.registry.rememberServer(homeServer)
                    app.registry.markNobodyOpen()
                    val restarted = app.restarted()
                    restarted.deviceServer = moved

                    restarted.device.startAdding() shouldBe DeviceAnswer.Done

                    restarted.account().server() shouldBe moved
                }
            }

            test("the password they signed in with proves their new PIN, so nobody asks for it twice") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.startAdding()
                    val account = app.signsIn(cat)
                    account.typedPassword = DEVICE_PASSWORD

                    app.device.choosePin("2222") shouldBe DeviceAnswer.Done

                    account.pinProvenBy shouldBe DEVICE_PASSWORD
                }
            }

            test("changing one's mind leaves nothing of the new person, and the first one behind their PIN") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.startAdding()
                    val home = checkNotNull(app.registry.joining())
                    app.signsIn(cat)

                    app.device.cancelSignIn() shouldBe DeviceAnswer.Done

                    app.accounts.getValue(home.id.value).signedOut shouldBe true
                    SystemFileSystem.exists(profileFolder(app.folder, home)) shouldBe false
                    app.registry.joining() shouldBe null
                    app.registry.profiles().size shouldBe 2
                    app.device.stage.value shouldBe DeviceStage.List
                    app.device.open(annasHome, "1111") shouldBe DeviceAnswer.WrongPin(triesLeft = 2)
                }
            }

            test("someone already here is sent to their own profile, and the second sign-in ends") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.showList()
                    app.device.open(bensHome, DEVICE_PIN)
                    app.device.showList()
                    app.device.startAdding()
                    val home = checkNotNull(app.registry.joining())
                    app.signsIn(benHimself, accountPin = DEVICE_PIN)

                    app.device.finishSignIn() shouldBe DeviceAnswer.AlreadyHere(bensHome)

                    app.accounts.getValue(home.id.value).signedOut shouldBe true
                    app.registry.profiles().size shouldBe 2
                    app.device.stage.value shouldBe DeviceStage.List
                }
            }

            test("when the account can't be asked about its PIN, they wait where they are") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.startAdding()
                    app.signsIn(cat).offline = true

                    app.device.finishSignIn().shouldBeInstanceOf<DeviceAnswer.Failed>()
                    app.device.stage.value
                        .shouldBeInstanceOf<DeviceStage.SigningIn>()
                }
            }

            test("an app stopped half way starts on the list, with the half-made profile gone") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.startAdding()
                    val home = checkNotNull(app.registry.joining())

                    val restarted = app.restarted()
                    restarted.registry.atStart() shouldBe null
                    restarted.device.tidyUp()

                    SystemFileSystem.exists(profileFolder(app.folder, home)) shouldBe false
                    restarted.registry.joining() shouldBe null
                    restarted.registry.atStart() shouldBe null
                }
            }

            test("an app stopped just as they were let in keeps their profile") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.startAdding()
                    val home = checkNotNull(app.registry.joining())
                    app.registry.add(home, cat)

                    val restarted = app.restarted()
                    restarted.device.tidyUp()

                    restarted.registry.profiles().map { it.home } shouldContainExactly [annasHome, bensHome, home]
                    SystemFileSystem.exists(profileFolder(app.folder, home)) shouldBe true
                }
            }
        }

        context("alone on a device that always asks who is listening") {
            test("whoever signs in is on the list from the next start, and gone from it once signed out") {
                runTest {
                    val app = FakeDevice(this, alwaysAsks = true)
                    app.accounts.getValue("anna").signedIn = null
                    testScheduler.runCurrent()
                    app.registry.atStart(alwaysAsks = true) shouldBe annasHome

                    app.accounts.getValue("anna").signedIn = annaHerself
                    testScheduler.runCurrent()
                    app
                        .restarted()
                        .device.stage.value shouldBe DeviceStage.List

                    app.accounts.getValue("anna").signedIn = null
                    testScheduler.runCurrent()
                    app.registry.atStart(alwaysAsks = true) shouldBe annasHome
                }
            }

            test("any other device remembers nobody until their library closes") {
                runTest {
                    val app = FakeDevice(this)
                    testScheduler.runCurrent()
                    app.registry
                        .profiles()
                        .single()
                        .person shouldBe null
                }
            }

            test("their library opens without a PIN, though they have one") {
                runTest {
                    val app = FakeDevice(this, alwaysAsks = true)
                    app.lock(annasHome).keep(newPinRecord(DEVICE_PIN))
                    testScheduler.runCurrent()
                    val restarted = app.restarted()

                    restarted.device.openOnlyPerson(annasHome) shouldBe DeviceAnswer.Done
                    restarted.device.stage.value shouldBe DeviceStage.Library(annasHome)
                }
            }

            test("a library that fails to open once can be tried again, still without a PIN") {
                runTest {
                    val app = FakeDevice(this, alwaysAsks = true)
                    testScheduler.runCurrent()
                    val restarted = app.restarted()
                    restarted.onOpen = { error("disk is busy") }
                    restarted.device.openOnlyPerson(annasHome) shouldBe DeviceAnswer.WontOpen
                    restarted.device.stage.value shouldBe DeviceStage.List

                    restarted.onOpen = {}
                    restarted.device.openOnlyPerson(annasHome) shouldBe DeviceAnswer.Done
                }
            }

            test("leaving their library doesn't start asking for a PIN they may not have") {
                runTest {
                    val app = FakeDevice(this, alwaysAsks = true)
                    testScheduler.runCurrent()
                    app.device.showList() shouldBe DeviceAnswer.Done
                    app.device.stage.value shouldBe DeviceStage.List

                    app.device.openOnlyPerson(annasHome) shouldBe DeviceAnswer.Done
                    app.device.showList() shouldBe DeviceAnswer.Done
                    app.restarted().device.openOnlyPerson(annasHome) shouldBe DeviceAnswer.Done
                }
            }

            test("taking everyone else off the list is no way around the PIN of whoever is left") {
                runTest {
                    val app = FakeDevice(this, alwaysAsks = true).shared()
                    app.device.showList()
                    app.device.remove(annasHome) shouldBe DeviceAnswer.Done

                    app.device.openOnlyPerson(bensHome) shouldBe DeviceAnswer.NotNow
                    val restarted = app.restarted()
                    restarted.device.openOnlyPerson(bensHome) shouldBe DeviceAnswer.NotNow
                    restarted.device.open(bensHome, DEVICE_PIN) shouldBe DeviceAnswer.Done
                    restarted.restarted().device.openOnlyPerson(bensHome) shouldBe DeviceAnswer.Done
                }
            }

            test("nobody gets in without a PIN while two are listed") {
                runTest {
                    val app = FakeDevice(this, alwaysAsks = true).shared()
                    app.restarted().device.openOnlyPerson(annasHome) shouldBe DeviceAnswer.NotNow
                }
            }
        }

        test("whoever is signed out on a shared device stays listed, and gets in with their password") {
            runTest {
                val app = FakeDevice(this, alwaysAsks = true).shared()
                app.device.showList()
                app.device.open(bensHome, DEVICE_PIN) shouldBe DeviceAnswer.Done
                app.accounts.getValue("ben").signedIn = null
                testScheduler.runCurrent()
                app.device.showList()

                app.listed(bensHome).person shouldBe benHimself
                app.device.openWithPassword(bensHome, DEVICE_PASSWORD) shouldBe DeviceAnswer.Done
            }
        }

        context("leaving") {
            test("signing out takes one person off the device and shows the list, even for one person left") {
                runTest {
                    val app = FakeDevice(this).shared()

                    app.device.signOut() shouldBe DeviceAnswer.Done

                    app.accounts.getValue("anna").signedOut shouldBe true
                    app.registry.profiles().map { it.home } shouldContainExactly [bensHome]
                    app.device.stage.value shouldBe DeviceStage.List
                    app.registry.atStart() shouldBe null
                    app.lock(annasHome).isSet() shouldBe false
                    app.device.open(bensHome, DEVICE_PIN) shouldBe DeviceAnswer.Done
                    app.registry.atStart() shouldBe bensHome
                }
            }

            test("what can't be sent stops a sign-out before anything is put away, unless it is confirmed") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.accounts.getValue("anna").unsent = true
                    app.steps.clear()

                    app.device.signOut() shouldBe DeviceAnswer.UnsentChanges

                    app.steps.shouldBeEmpty()
                    app.device.stage.value shouldBe DeviceStage.Library(annasHome)
                    app.accounts.getValue("anna").signedOut shouldBe false
                    app.registry.profiles().size shouldBe 2

                    app.device.signOut(evenIfUnsent = true) shouldBe DeviceAnswer.Done
                    app.accounts.getValue("anna").signedOut shouldBe true
                    app.registry.profiles().map { it.home } shouldContainExactly [bensHome]
                }
            }

            test("once the last person is gone the device starts afresh, with nobody signed in") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.signOut()
                    app.device.open(bensHome, DEVICE_PIN)

                    app.device.signOut() shouldBe DeviceAnswer.Done

                    val fresh = app.registry.profiles().single()
                    fresh.person shouldBe null
                    fresh.home shouldNotBe bensHome
                    app.device.stage.value shouldBe DeviceStage.Library(fresh.home)
                    app.registry.atStart() shouldBe fresh.home
                }
            }

            test("anyone can remove someone from the list, with no PIN and no library shown") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.showList()
                    app.steps.clear()

                    app.device.remove(bensHome) shouldBe DeviceAnswer.Done

                    app.steps shouldNotContain "enter Library"
                    app.accounts.getValue("ben").signedOut shouldBe true
                    app.registry.profiles().map { it.home } shouldContainExactly [annasHome]
                    SystemFileSystem.exists(profileFolder(app.folder, bensHome)) shouldBe false
                    app.registry.atStart() shouldBe null
                }
            }

            test("listening that can't be sent stops a removal, unless it is confirmed") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.showList()
                    app.accounts.getValue("ben").unsent = true

                    app.device.remove(bensHome) shouldBe DeviceAnswer.UnsentChanges
                    app.registry.profiles().size shouldBe 2
                    app.current shouldBe null

                    app.device.remove(bensHome, evenIfUnsent = true) shouldBe DeviceAnswer.Done
                    app.registry.profiles().size shouldBe 1
                }
            }

            test("a profile that won't open can still be removed, once confirmed") {
                runTest {
                    val app = FakeDevice(this).shared()
                    app.device.showList()
                    app.onOpen = { if (it == bensHome) error("its database is broken") }

                    app.device.remove(bensHome) shouldBe DeviceAnswer.UnsentChanges
                    app.device.remove(bensHome, evenIfUnsent = true) shouldBe DeviceAnswer.Done
                    app.registry.profiles().size shouldBe 1
                }
            }
        }

        test("the screen that asked can go away and the change still finishes") {
            runTest {
                val app = FakeDevice(this).shared()
                val screen = launch { val _ = app.device.showList() }
                app.onLeave = { screen.cancel() }

                advanceUntilIdle()

                app.steps.last() shouldBe "enter List"
            }
        }
    })
