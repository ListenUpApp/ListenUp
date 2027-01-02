package com.calypsan.listenup.client.presentation.profiles

import com.calypsan.listenup.api.dto.image.ImageFrame
import com.calypsan.listenup.client.data.profile.DeviceStage
import com.calypsan.listenup.client.data.profile.FakeDevice
import com.calypsan.listenup.client.presentation.auth.SignOutStep
import com.calypsan.listenup.client.data.profile.DEVICE_PASSWORD
import com.calypsan.listenup.client.data.profile.DEVICE_PIN
import com.calypsan.listenup.client.data.profile.LibraryPhoto
import com.calypsan.listenup.client.data.profile.ProfilePerson
import com.calypsan.listenup.client.data.profile.annasHome
import com.calypsan.listenup.client.data.profile.bensHome
import com.calypsan.listenup.client.data.profile.benHimself
import com.calypsan.listenup.client.data.profile.cat
import com.calypsan.listenup.client.data.profile.homeServer
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.writeString
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class DeviceScreensTest :
    FunSpec({
        context("the list") {
            test("switching shows everyone, in the order they came") {
                onScreens {
                    screens.switchProfile()
                    settle()

                    people().faces.map { it.name } shouldContainExactly ["Anna", "Ben"]
                    people().faces.map { it.email } shouldContainExactly [null, null]
                }
            }

            test("a library that fails as it closes still leads to everyone, and to the next library") {
                onScreens {
                    app.accounts.getValue("anna").onPerson = { error("its database is broken") }
                    screens.switchProfile()
                    settle()

                    people().faces.map { it.name } shouldContainExactly ["Anna", "Ben"]
                    choose("ben")
                    screens.enterPin(DEVICE_PIN)
                    settle()
                    screen shouldBe DeviceScreen.Library
                }
            }

            test("a sign-out that fails ends at the list, where it can be tried again") {
                onScreens {
                    app.accounts.getValue("anna").onSignOut = { error("the tokens stay") }
                    screens.signingOut.start()
                    settle()

                    people().faces.map { it.name } shouldContainExactly ["Anna", "Ben"]
                    screens.signingOut.step.value shouldBe SignOutStep.Idle
                }
            }

            test("only people who share a first name also show their email") {
                onScreens {
                    app.registry.describe(bensHome, ProfilePerson("u-ben", "anna Berg", "ben@example.com"))
                    app.accounts.getValue("anna").signedIn = ProfilePerson("u-anna", "Anna Holm", "anna@example.com")
                    screens.switchProfile()
                    settle()

                    people().faces.map { it.email } shouldContainExactly ["anna@example.com", "ben@example.com"]
                }
            }

            test("whoever has a photo is shown with it, in the list and at the keypad") {
                onScreens {
                    val file = Path(app.folder, "anna.jpg")
                    SystemFileSystem.sink(file).buffered().use { it.writeString("anna") }
                    val frame = ImageFrame(focusX = 0.4, focusY = 0.3, zoom = 2.0)
                    app.accounts
                        .getValue("anna")
                        .photo.value = LibraryPhoto.Here(file, frame)
                    screens.switchProfile()
                    settle()
                    val [anna, ben] = people().faces

                    anna.photo?.frame shouldBe frame
                    anna.photo?.path shouldBe app.device.photoOf(app.listed(annasHome))?.toString()
                    ben.photo shouldBe null
                    choose("original")
                    keypad().face shouldBe anna
                }
            }

            test("a new account is offered only where the server takes them") {
                onScreens {
                    app.accounts.getValue("anna").onServer = homeServer.copy(takesNewAccounts = false)
                    screens.switchProfile()
                    settle()
                    people().offersNewAccount shouldBe false

                    app.registry.rememberServer(homeServer)
                    screens.answerNo()
                    people().offersNewAccount shouldBe true
                }
            }

            test("it says who was listening last") {
                onList {
                    people().lastId shouldBe "original"
                    choose("ben")
                    screens.enterPin(DEVICE_PIN)
                    settle()
                    screens.switchProfile()
                    settle()
                    people().lastId shouldBe "ben"
                }
            }

            test("someone alone on a device that always asks goes straight from their face to their library") {
                runTest {
                    val before = FakeDevice(this, alwaysAsks = true)
                    testScheduler.runCurrent()
                    val alone = OnScreens(this, before.restarted())
                    alone.settle()
                    try {
                        alone.people().faces.map { it.name } shouldContainExactly ["Anna"]
                        alone.people().asksForPins shouldBe false
                        alone.screens.choose("original")
                        alone.settle()
                        alone.screen shouldBe DeviceScreen.Library
                    } finally {
                        alone.scope.cancel()
                    }
                }
            }

            test("with several people here it asks for PINs") {
                onList { people().asksForPins shouldBe true }
            }

            test("Back leaves the app: nothing is behind the list") {
                onList { screens.back() shouldBe false }
            }
        }

        context("the keypad") {
            test("the right PIN shows the face, then the library") {
                onList {
                    val seen = mutableListOf<DeviceScreen>()
                    test.backgroundScope.launch { screens.screen.collect { seen += it } }
                    app.onOpen = { delay(1.seconds) }
                    // Online, the keypad opens Ben's graph to look for a new PIN, and the library follows at once.
                    online.value = false
                    choose("ben")
                    screens.enterPin(DEVICE_PIN)
                    settle()

                    screen shouldBe DeviceScreen.Library
                    app.device.stage.value shouldBe DeviceStage.Library(bensHome)
                    seen.filterIsInstance<DeviceScreen.Opening>().map { it.face?.name } shouldContainExactly ["Ben"]
                }
            }

            test("a wrong one says how many are left, and warns when being offline makes it worse") {
                onList {
                    choose("ben")
                    screens.enterPin("0000")
                    settle()
                    keypad().problem shouldBe PinProblem.Wrong(triesLeft = 2, isOffline = false)

                    online.value = false
                    screens.enterPin("0000")
                    settle()
                    keypad().problem shouldBe PinProblem.Wrong(triesLeft = 1, isOffline = true)
                }
            }

            test("after three only the password helps, and the screen carries on once back online") {
                onList {
                    online.value = false
                    choose("ben")
                    repeat(3) {
                        screens.enterPin("0000")
                        settle()
                    }
                    password().reason shouldBe PasswordReason.TOO_MANY_TRIES
                    password().isOnline shouldBe false

                    online.value = true
                    settle()
                    password().isOnline shouldBe true
                }
            }

            test("once locked the keypad doesn't come back: picking the face, or a forgotten PIN, asks for the password") {
                onList {
                    lockBen()
                    screens.back() shouldBe true

                    choose("ben")
                    password().reason shouldBe PasswordReason.TOO_MANY_TRIES
                    screens.back() shouldBe true

                    screens.forgotPinOf("ben")
                    settle()
                    password().reason shouldBe PasswordReason.TOO_MANY_TRIES
                    screens.back() shouldBe true
                    people().faces.map { it.name } shouldContainExactly ["Anna", "Ben"]
                }
            }

            test("a PIN forgotten on the list leads to the password, and Back from there to the keypad") {
                onList {
                    screens.forgotPinOf("ben")
                    settle()
                    password().reason shouldBe PasswordReason.FORGOT_PIN

                    screens.back() shouldBe true
                    keypad().problem shouldBe null
                }
            }

            test("storage that can't be read is not a wrong PIN") {
                onList {
                    choose("ben")
                    app.storage.isUnavailable = true
                    screens.enterPin(DEVICE_PIN)
                    settle()
                    keypad().problem shouldBe PinProblem.CantCheck

                    app.storage.isUnavailable = false
                    screens.tryPinAgain()
                    keypad().problem shouldBe null
                    screens.enterPin(DEVICE_PIN)
                    settle()
                    screen shouldBe DeviceScreen.Library
                }
            }

            test("a second tap while one PIN is being checked does nothing") {
                onList {
                    choose("ben")
                    screens.enterPin("0000")
                    screens.enterPin("0000")
                    settle()
                    keypad().problem shouldBe PinProblem.Wrong(triesLeft = 2, isOffline = false)
                }
            }

            test("a library that won't open leads back to the list, which says so") {
                onList {
                    app.onOpen = { error("its database is broken") }
                    choose("ben")
                    screens.enterPin(DEVICE_PIN)
                    settle()
                    people().notice shouldBe PeopleNotice.CouldNotOpen("Ben")
                    people().faces.last().needsSignIn shouldBe false

                    choose("ben")
                    screens.enterPin(DEVICE_PIN)
                    settle()
                    people().faces.last().needsSignIn shouldBe true

                    app.onOpen = {}
                    choose("ben")
                    people().question.shouldBeInstanceOf<PeopleQuestion.SignInAgain>()
                    screens.answerYes()
                    settle()
                    screen.shouldBeInstanceOf<DeviceScreen.SignIn>()
                }
            }
        }

        context("a forgotten PIN") {
            test("the password, then a new PIN twice, opens the library") {
                onList {
                    choose("ben")
                    screens.forgotPin()
                    password().reason shouldBe PasswordReason.FORGOT_PIN

                    screens.enterPassword("not this one")
                    settle()
                    password().problem shouldBe PasswordProblem.WRONG

                    screens.enterPassword(DEVICE_PASSWORD)
                    settle()
                    screen shouldBe DeviceScreen.ChoosePin("Ben", isNewPerson = false)
                    screens.choosePin("5555")
                    screens.choosePin("5555")
                    settle()
                    screen shouldBe DeviceScreen.Library
                    app.lock(bensHome).tryPin("5555").toString() shouldBe "Right"
                }
            }

            test("Back steps to the keypad, and after the password to the list") {
                onList {
                    choose("ben")
                    screens.forgotPin()
                    screens.back() shouldBe true
                    keypad().face.name shouldBe "Ben"

                    screens.forgotPin()
                    screens.enterPassword(DEVICE_PASSWORD)
                    settle()
                    screens.back() shouldBe true
                    settle()
                    people().question shouldBe null
                    app.current shouldBe null
                }
            }
        }

        context("a PIN changed on another device") {
            test("it is fetched as soon as they are picked, and the old one no longer opens anything") {
                onList {
                    ben.accountPin = "5555"
                    choose("ben")
                    settle()

                    keypad().isNewPin shouldBe true
                    screens.enterPin(DEVICE_PIN)
                    settle()
                    keypad().problem shouldBe PinProblem.Wrong(triesLeft = 2, isOffline = false)
                    screens.enterPin("5555")
                    settle()
                    screen shouldBe DeviceScreen.Library
                }
            }

            test("a locked profile asks for the new PIN by itself") {
                onList {
                    lockBen()
                    password().reason shouldBe PasswordReason.TOO_MANY_TRIES

                    ben.accountPin = "5555"
                    wait(6.seconds)

                    keypad().isNewPin shouldBe true
                    screens.enterPin("5555")
                    settle()
                    screen shouldBe DeviceScreen.Library
                }
            }

            test("the same PIN as before changes nothing, and a locked profile stays locked") {
                onList {
                    ben.accountPin = "5555"
                    choose("ben")
                    settle()
                    repeat(3) {
                        screens.enterPin("0000")
                        settle()
                    }
                    wait(20.seconds)

                    password().reason shouldBe PasswordReason.TOO_MANY_TRIES
                    ben.refreshes shouldBeGreaterThan 3
                }
            }

            test("offline nothing is asked, and once back online it is") {
                onList {
                    online.value = false
                    lockBen()
                    ben.accountPin = "5555"
                    wait(20.seconds)
                    password().isOnline shouldBe false
                    ben.refreshes shouldBe 0

                    online.value = true
                    wait(1.seconds)
                    keypad().isNewPin shouldBe true
                }
            }

            test("a PIN someone made elsewhere lets the next person be added") {
                onList {
                    app.lock(bensHome).forget()
                    screens.addSomeone()
                    settle()
                    password().reason shouldBe PasswordReason.NO_PIN_YET

                    ben.accountPin = "5555"
                    wait(6.seconds)
                    settle()
                    screen.shouldBeInstanceOf<DeviceScreen.SignIn>()
                }
            }

            test("whoever has no PIN is asked for the password, with the right reason, and then for a new PIN") {
                onList {
                    app.lock(bensHome).forget()
                    screens.forgotPinOf("ben")
                    settle()
                    password().reason shouldBe PasswordReason.NO_PIN_YET
                    screens.back() shouldBe true

                    choose("ben")
                    password().reason shouldBe PasswordReason.NO_PIN_YET

                    screens.enterPassword(DEVICE_PASSWORD)
                    settle()
                    screen shouldBe DeviceScreen.ChoosePin("Ben", isNewPerson = false)
                    screens.choosePin("5555")
                    screens.choosePin("5555")
                    settle()
                    screen shouldBe DeviceScreen.Library
                }
            }

            test("a PIN that is gone by the time it is typed leads to the password too") {
                onList {
                    choose("ben")
                    app.lock(bensHome).forget()
                    screens.enterPin(DEVICE_PIN)
                    settle()
                    password().reason shouldBe PasswordReason.NO_PIN_YET
                }
            }

            test("a PIN made elsewhere by whoever is let in brings up their keypad") {
                onList {
                    app.lock(bensHome).forget()
                    choose("ben")

                    ben.accountPin = "5555"
                    wait(6.seconds)
                    settle()
                    keypad().isNewPin shouldBe true
                }
            }

            test("going back to the list leaves nobody's profile open") {
                onList {
                    choose("ben")
                    settle()
                    app.current shouldBe bensHome

                    screens.back()
                    wait(1.seconds)
                    app.current shouldBe null
                    app.device.stage.value shouldBe DeviceStage.List
                }
            }

            test("a password being checked is not interrupted by a new PIN") {
                onList {
                    choose("ben")
                    settle()
                    screens.forgotPin()
                    screens.enterPassword(DEVICE_PASSWORD)
                    ben.accountPin = "5555"
                    settle()
                    wait(20.seconds)
                    screen.shouldBeInstanceOf<DeviceScreen.ChoosePin>()
                }
            }
        }

        context("a forgotten password") {
            test("once reset it signs them in, and only a new PIN is left to choose") {
                onList {
                    choose("ben")
                    screens.forgotPin()
                    screens.forgotPassword()
                    settle()
                    screen shouldBe
                        DeviceScreen.ResetPassword(password = asked("Ben"), email = "ben@example.com")
                    app.device.stage.value shouldBe DeviceStage.SigningIn(bensHome)

                    ben.password = "a new password"
                    ben.typedPassword = "a new password"
                    screens.passwordReset()
                    settle()
                    screen shouldBe DeviceScreen.ChoosePin("Ben", isNewPerson = false)
                    repeat(2) { screens.choosePin("5555") }
                    settle()
                    screen shouldBe DeviceScreen.Library
                    ben.pinProvenBy shouldBe "a new password"
                }
            }

            test("Back returns to the password, and leaves nobody's profile open but the one looked at") {
                onList {
                    choose("ben")
                    screens.forgotPin()
                    screens.forgotPassword()
                    settle()
                    screens.back() shouldBe true
                    settle()

                    password().reason shouldBe PasswordReason.FORGOT_PIN
                    app.device.stage.value shouldBe DeviceStage.List
                    screens.back()
                    keypad().face.name shouldBe "Ben"
                }
            }

            test("when signing in fails after the reset, the password is asked for, with why") {
                onList {
                    lockBen()
                    screens.forgotPassword()
                    settle()
                    ben.offline = true
                    screens.passwordReset()
                    settle()

                    password().reason shouldBe PasswordReason.TOO_MANY_TRIES
                    password().problem shouldBe PasswordProblem.NO_SERVER
                    app.device.stage.value shouldBe DeviceStage.List
                }
            }
        }

        context("adding someone") {
            test("from a library it needs a PIN first, and says so without closing anything") {
                runTest {
                    val app = FakeDevice(this)
                    val screens = DeviceScreens(app.device, MutableStateFlow(true), backgroundScope)

                    screens.leaveToAdd() shouldBe LeaveToAdd.PIN_NEEDED
                    screens.screen.value shouldBe DeviceScreen.Library
                    app.steps.shouldBeEmpty()
                }
            }

            test("when a place for someone new won't open the list shows") {
                onScreens {
                    app.onOpen = { error("its database is broken") }

                    screens.leaveToAdd() shouldBe LeaveToAdd.NOT_NOW
                    settle()

                    people().faces.map { it.name } shouldContainExactly ["Anna", "Ben"]
                }
            }

            test("the screen that asked closes with its library, and the sign-in screens still show") {
                onScreens {
                    val library = CoroutineScope(SupervisorJob() + StandardTestDispatcher(test.testScheduler))
                    app.onLeave = { library.cancel() }

                    library.launch { screens.leaveToAdd() }
                    test.testScheduler.runCurrent()
                    settle()

                    screen shouldBe DeviceScreen.SignIn(staying = "Anna")
                }
            }

            test("the new person signs in, makes a PIN, and is in") {
                onScreens {
                    screens.leaveToAdd() shouldBe LeaveToAdd.LEFT
                    settle()
                    screen shouldBe DeviceScreen.SignIn(staying = "Anna")

                    app.signsIn(cat)
                    screens.signedIn()
                    settle()
                    screen shouldBe DeviceScreen.ChoosePin("Cat", isNewPerson = true)
                    screens.choosePin("2222")
                    screens.choosePin("2223")
                    screen shouldBe
                        DeviceScreen.ChoosePin("Cat", isNewPerson = true, problem = NewPinProblem.DIFFERENT)
                    screens.choosePin("2222")
                    screens.choosePin("2222")
                    settle()
                    screen shouldBe DeviceScreen.Library
                    app.registry.profiles().map { it.person?.name } shouldContain "Cat"
                }
            }

            test("leaving before the PIN asks first, then says they weren't added") {
                onScreens {
                    screens.leaveToAdd()
                    settle()
                    app.signsIn(cat)
                    screens.signedIn()
                    settle()

                    screens.back() shouldBe true
                    (screen as DeviceScreen.ChoosePin).asksToStop shouldBe true
                    screens.keepAdding()
                    (screen as DeviceScreen.ChoosePin).asksToStop shouldBe false
                    screens.back()
                    screens.stopAdding()
                    settle()
                    people().notice shouldBe PeopleNotice.NotAdded("Cat")
                    people().faces.map { it.name } shouldContainExactly ["Anna", "Ben"]
                }
            }

            test("Back on the sign-in screens shows the list, never the first person's library") {
                onScreens {
                    screens.leaveToAdd()
                    settle()
                    screens.back() shouldBe true
                    settle()
                    people().notice shouldBe null
                    app.current shouldBe null
                }
            }

            test("someone already here goes to their own keypad") {
                onScreens {
                    screens.leaveToAdd()
                    settle()
                    app.signsIn(benHimself)
                    screens.signedIn()
                    settle()
                    keypad().face.name shouldBe "Ben"
                    keypad().isAlreadyHere shouldBe true
                }
            }

            test("when the server can't say whether they have a PIN they can try again") {
                onScreens {
                    screens.leaveToAdd()
                    settle()
                    app.signsIn(cat, accountPin = "7777").offline = true
                    screens.signedIn()
                    settle()
                    screen shouldBe DeviceScreen.FinishSignIn(isOffline = true)

                    app.signsIn(cat, accountPin = "7777").offline = false
                    screens.signedIn()
                    settle()
                    screen shouldBe DeviceScreen.Library
                }
            }

            test("someone who joined with a code and has no PIN waits until they have made one elsewhere") {
                onScreens {
                    screens.leaveToAdd()
                    settle()
                    val account = app.signsIn(cat).apply { typedPassword = null }
                    screens.signedIn()
                    settle()
                    val waiting = screen.shouldBeInstanceOf<DeviceScreen.MakePin>()
                    waiting.face.name shouldBe "Cat"

                    screens.signedIn()
                    settle()
                    screen shouldBe waiting

                    account.offline = true
                    screens.signedIn()
                    settle()
                    screen shouldBe waiting

                    account.offline = false
                    account.accountPin = "7777"
                    screens.signedIn()
                    settle()
                    screen shouldBe DeviceScreen.Library
                }
            }

            test("a new account starts at the form for one") {
                onList {
                    screens.addSomeone(withNewAccount = true)
                    settle()
                    (screen as DeviceScreen.SignIn).startsWithNewAccount shouldBe true
                }
            }
        }

        context("leaving") {
            test("anyone is removed after one question, and the list stays up meanwhile") {
                onList {
                    val seen = mutableListOf<DeviceScreen>()
                    test.backgroundScope.launch { screens.screen.collect { seen += it } }
                    screens.askToRemove("ben")
                    screens.answerYes()
                    settle()

                    people().notice shouldBe PeopleNotice.Removed("Ben")
                    people().faces.map { it.name } shouldContainExactly ["Anna"]
                    seen.filterNot { it is DeviceScreen.People }.shouldBeEmpty()
                }
            }

            test("what can't be sent is said before it is lost") {
                onList {
                    app.accounts.getValue("ben").unsent = true
                    screens.askToRemove("ben")
                    screens.answerYes()
                    settle()
                    people().question.shouldBeInstanceOf<PeopleQuestion.Remove>().losesChanges shouldBe true
                    people().faces.size shouldBe 2

                    screens.answerYes()
                    settle()
                    people().faces.size shouldBe 1
                }
            }

            test("signing out asks before it loses anything, and Cancel leaves the library as it was") {
                onScreens {
                    val seen = mutableListOf<DeviceScreen>()
                    test.backgroundScope.launch { screens.screen.collect { seen += it } }
                    app.accounts.getValue("anna").unsent = true

                    screens.signingOut.start()
                    settle()
                    screens.signingOut.step.value shouldBe SignOutStep.Asking
                    screens.signingOut.cancel()
                    settle()

                    seen shouldContainExactly [DeviceScreen.Library]
                    screens.isShared shouldBe true

                    screens.signingOut.start()
                    settle()
                    screens.signingOut.goAhead()
                    settle()
                    screens.signingOut.step.value shouldBe SignOutStep.Idle
                    people().notice shouldBe PeopleNotice.SignedOut("Anna")
                    people().faces.map { it.name } shouldContainExactly ["Ben"]
                }
            }

            test("the question goes with the library it is about") {
                onScreens {
                    app.accounts.getValue("anna").unsent = true
                    screens.signingOut.start()
                    settle()
                    screens.switchProfile()
                    settle()

                    people().faces.size shouldBe 2
                    screens.signingOut.step.value shouldBe SignOutStep.Idle
                }
            }

            test("signing out names who left; the last one leaves a device ready for anyone") {
                onScreens {
                    screens.isShared shouldBe true
                    screens.signingOut.start()
                    settle()
                    people().notice shouldBe PeopleNotice.SignedOut("Anna")

                    screens.askToRemove("ben")
                    screens.answerYes()
                    settle()
                    screen shouldBe DeviceScreen.Library
                    screens.isShared shouldBe false
                }
            }
        }
    })

/** Anna's library is open, Ben is here as well, and both have a DEVICE_PIN. */
private class OnScreens(
    val test: TestScope,
    val app: FakeDevice,
) {
    val online = MutableStateFlow(true)
    val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(test.testScheduler))
    val screens = DeviceScreens(app.device, online, scope)
    val screen get() = screens.screen.value

    /** What the screens listen to for as long as they live. */
    private val listening =
        scope.coroutineContext.job.children
            .toSet()

    /** Waits for what was asked for. Checking a PIN runs on real threads, which the test's clock knows nothing of. */
    suspend fun settle() {
        scope.coroutineContext.job.children
            .filter { it !in listening }
            .forEach { it.join() }
        test.testScheduler.runCurrent()
    }

    val ben get() = app.accounts.getValue("ben")

    suspend fun wait(duration: Duration) {
        test.testScheduler.advanceTimeBy(duration)
        settle()
    }

    /** Picks a face, and waits for the page that follows. */
    suspend fun choose(id: String) {
        screens.choose(id)
        settle()
    }

    suspend fun lockBen() {
        choose("ben")
        repeat(3) {
            screens.enterPin("0000")
            settle()
        }
    }

    fun asked(name: String) = DeviceScreen.EnterPassword(ProfileFace("ben", name, "u-ben"), PasswordReason.FORGOT_PIN)

    fun people() = screen.shouldBeInstanceOf<DeviceScreen.People>()

    fun keypad() = screen.shouldBeInstanceOf<DeviceScreen.EnterPin>()

    fun password() = screen.shouldBeInstanceOf<DeviceScreen.EnterPassword>()
}

private fun onScreens(block: suspend OnScreens.() -> Unit) =
    runTest {
        val onScreens = OnScreens(this, FakeDevice(this).shared())
        onScreens.settle()
        try {
            onScreens.block()
        } finally {
            onScreens.scope.cancel()
        }
    }

private fun onList(block: suspend OnScreens.() -> Unit) =
    onScreens {
        screens.switchProfile()
        settle()
        block()
    }
