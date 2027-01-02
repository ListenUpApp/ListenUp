package com.calypsan.listenup.client.presentation.profiles

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.ProfileError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.data.profile.DeviceAnswer
import com.calypsan.listenup.client.data.profile.DeviceStage
import com.calypsan.listenup.client.data.profile.ListedProfile
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.profile.SharedDevice
import com.calypsan.listenup.client.data.profile.isBroken
import com.calypsan.listenup.client.data.profile.isPin
import com.calypsan.listenup.client.presentation.auth.SignOut
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

/** What came of asking to leave a library so that someone can be added. */
enum class LeaveToAdd {
    /** The sign-in screens show. */
    LEFT,

    /** Whoever is here has no PIN yet. Nothing changed. */
    PIN_NEEDED,

    /** Not right now: secure storage can't say who has a PIN, or something else is going on. Nothing changed. */
    NOT_NOW,
}

/** How often a screen that only a password or a new PIN gets past asks whether there is a new PIN. */
private val LOOK_AGAIN_AFTER = 5.seconds

/**
 * Everything the app shows about the people on this device: who is listening, the keypad, the password, a new PIN.
 *
 * Both apps draw [screen] and call back. Like [SharedDevice] it lives outside Koin, for the life of the process, and
 * [scope] runs on the main thread. A call that doesn't fit what is on screen, a second tap for example, does nothing.
 */
class DeviceScreens internal constructor(
    private val device: SharedDevice,
    private val online: StateFlow<Boolean>,
    private val scope: CoroutineScope,
) {
    val screen: StateFlow<DeviceScreen>
        field = MutableStateFlow(if (device.stage.value is DeviceStage.Library) DeviceScreen.Library else people())

    /** Signing out whoever's library is open. The others stay. It asks first when that would lose something. */
    val signingOut = SignOut(scope, ::tryToSignOut)

    private var isActing = false

    /** Whose face shows while their library opens. */
    private var opening: ProfileFace? = null

    /** While someone is removed the list stays up. */
    private var isRemoving = false

    /** Whether the password is asked for only so that someone else can be added, not to let its person in. */
    private var isPasswordToAdd = false

    /** The new PIN as typed the first time. */
    private var firstPin: String? = null

    init {
        scope.launch {
            device.stage.collect { stage ->
                when (stage) {
                    is DeviceStage.Library -> {
                        screen.value = DeviceScreen.Library
                    }

                    DeviceStage.Moving -> {
                        // Its question was about the library that is closing.
                        signingOut.cancel()
                        if (!isRemoving) screen.value = DeviceScreen.Opening(opening)
                    }

                    DeviceStage.List, is DeviceStage.SigningIn -> {}
                }
            }
        }
        scope.launch {
            online.collect { isOnline ->
                screen.update { if (it is DeviceScreen.EnterPassword) it.copy(isOnline = isOnline) else it }
            }
        }
        scope.launch {
            combine(screen, online) { now, isOnline -> now.pinWait.takeIf { isOnline || it == PinWait.Over } }
                .distinctUntilChanged()
                .collectLatest { wait -> if (wait != null) followPin(wait) }
        }
    }

    /** Whether more than one person is on this device, which is when leaving a library leads to the others. */
    val isShared: Boolean get() = device.profiles().size > 1

    /** Whether the person with [userId] already has a profile on this device. */
    fun isHere(userId: String): Boolean = device.profiles().any { it.person?.userId == userId }

    // region From a library

    /** Closes the open library and shows who else is here. */
    fun switchProfile() {
        act {
            if (device.showList() == DeviceAnswer.Done) screen.value = people()
        }
    }

    /**
     * Closes the open library for someone new to sign in. It runs to its end even when the caller doesn't: the caller
     * is a screen of the library that closes.
     */
    suspend fun leaveToAdd(): LeaveToAdd = scope.async { leaveOpenLibraryToAdd() }.await()

    private suspend fun leaveOpenLibraryToAdd(): LeaveToAdd {
        if (isActing) return LeaveToAdd.NOT_NOW
        return acting {
            when (startAdding(withNewAccount = false)) {
                DeviceAnswer.Done -> LeaveToAdd.LEFT

                is DeviceAnswer.PinNeeded -> LeaveToAdd.PIN_NEEDED

                DeviceAnswer.CantTell, DeviceAnswer.WontOpen, DeviceAnswer.NotNow, DeviceAnswer.PasswordNeeded,
                DeviceAnswer.UnsentChanges, is DeviceAnswer.WrongPin, is DeviceAnswer.AlreadyHere,
                is DeviceAnswer.Failed,
                -> LeaveToAdd.NOT_NOW
            }
        }
    }

    private suspend fun tryToSignOut(evenIfUnsent: Boolean): Boolean {
        if (isActing) return true
        return acting {
            val leaving = device.person()
            val answer = device.signOut(evenIfUnsent)
            if (answer == DeviceAnswer.Done && device.stage.value == DeviceStage.List) {
                screen.value = people(leaving?.let { PeopleNotice.SignedOut(firstNameOf(it.name)) })
            }
            answer != DeviceAnswer.UnsentChanges
        }
    }

    // endregion

    // region The list

    fun choose(id: String) {
        val face = shownFace(id) ?: return
        val home = homeOf(id) ?: return
        when {
            face.needsSignIn -> screen.value = people(PeopleQuestion.SignInAgain(face))
            device.opensWithoutPin(home) -> openOnlyPerson(home, face)
            else -> act { askToLetIn(home, face) }
        }
    }

    /** The keypad, or the password straight away where no PIN would be taken any more. */
    private suspend fun askToLetIn(
        home: ProfileHome,
        face: ProfileFace,
        isAlreadyHere: Boolean = false,
    ) {
        val reason = whyNoPinHelps(home)
        if (reason == null) {
            screen.value = DeviceScreen.EnterPin(face, isAlreadyHere = isAlreadyHere)
        } else {
            askPassword(home, reason)
        }
    }

    /** Null while a PIN opens [home]. */
    private suspend fun whyNoPinHelps(home: ProfileHome): PasswordReason? =
        when {
            device.needsPassword(home) -> PasswordReason.TOO_MANY_TRIES
            device.lacksPin(home) -> PasswordReason.NO_PIN_YET
            else -> null
        }

    private fun openOnlyPerson(
        home: ProfileHome,
        face: ProfileFace,
    ) = act {
        opening = face
        if (device.openOnlyPerson(home) != DeviceAnswer.Done) {
            screen.value = people(PeopleNotice.CouldNotOpen(face.firstName))
        }
    }

    /** Someone new signs in, or first makes an account if [withNewAccount]. */
    fun addSomeone(withNewAccount: Boolean = false) {
        act {
            if (screen.value !is DeviceScreen.People) return@act
            when (val answer = startAdding(withNewAccount)) {
                is DeviceAnswer.PinNeeded -> askPassword(answer.home, PasswordReason.NO_PIN_YET, isToAdd = true)

                DeviceAnswer.CantTell -> screen.value = people(PeopleNotice.CantAddNow)

                DeviceAnswer.WontOpen -> screen.value = people(PeopleNotice.CouldNotOpen(""))

                DeviceAnswer.Done,
                is DeviceAnswer.WrongPin,
                DeviceAnswer.PasswordNeeded,
                is DeviceAnswer.AlreadyHere,
                DeviceAnswer.UnsentChanges,
                is DeviceAnswer.Failed,
                DeviceAnswer.NotNow,
                -> Unit
            }
        }
    }

    fun askToRemove(id: String) {
        shownFace(id)?.let { screen.value = people(PeopleQuestion.Remove(it)) }
    }

    /** Goes ahead with what the [PeopleQuestion] on screen asks. */
    fun answerYes() {
        when (val question = (screen.value as? DeviceScreen.People)?.question) {
            is PeopleQuestion.SignInAgain -> addSomeone()
            is PeopleQuestion.Remove -> remove(question)
            null -> Unit
        }
    }

    fun answerNo() {
        if (screen.value is DeviceScreen.People && !isActing) screen.value = people()
    }

    /** The notice on the list has been read. */
    fun noticeShown() {
        screen.update { if (it is DeviceScreen.People) it.copy(notice = null) else it }
    }

    // endregion

    // region Getting in

    /** Tries [pin], all four digits. */
    fun enterPin(pin: String) {
        act {
            val asked = screen.value as? DeviceScreen.EnterPin ?: return@act
            if (!isPin(pin)) return@act
            val home = homeOf(asked.face.id) ?: return@act
            screen.value = asked.copy(isChecking = true, problem = null)
            opening = asked.face
            when (val answer = device.open(home, pin)) {
                is DeviceAnswer.WrongPin -> {
                    val problem = PinProblem.Wrong(answer.triesLeft, isOffline = !online.value)
                    screen.value = DeviceScreen.EnterPin(asked.face, problem = problem)
                }

                DeviceAnswer.CantTell -> {
                    screen.value = DeviceScreen.EnterPin(asked.face, problem = PinProblem.CantCheck)
                }

                DeviceAnswer.PasswordNeeded -> {
                    askPassword(home, PasswordReason.TOO_MANY_TRIES)
                }

                is DeviceAnswer.PinNeeded -> {
                    askPassword(home, PasswordReason.NO_PIN_YET)
                }

                DeviceAnswer.WontOpen -> {
                    screen.value = people(PeopleNotice.CouldNotOpen(asked.face.firstName))
                }

                DeviceAnswer.Done -> {}

                is DeviceAnswer.AlreadyHere,
                DeviceAnswer.UnsentChanges,
                is DeviceAnswer.Failed,
                DeviceAnswer.NotNow,
                -> {
                    screen.value = DeviceScreen.EnterPin(asked.face)
                }
            }
        }
    }

    /** Goes back from "can't check" to an empty keypad. */
    fun tryPinAgain() {
        screen.update { if (it is DeviceScreen.EnterPin && !it.isChecking) it.copy(problem = null) else it }
    }

    fun forgotPin() {
        val asked = screen.value as? DeviceScreen.EnterPin ?: return
        if (isActing) return
        isPasswordToAdd = false
        screen.value =
            DeviceScreen.EnterPassword(asked.face, PasswordReason.FORGOT_PIN, isOnline = online.value)
    }

    /** [forgotPin] of the person with [id], from the list, for a keypad with no room to ask it. */
    fun forgotPinOf(id: String) {
        val face = shownFace(id) ?: return
        val home = homeOf(id) ?: return
        if (face.needsSignIn || device.opensWithoutPin(home)) return choose(id)
        act { askPassword(home, whyNoPinHelps(home) ?: PasswordReason.FORGOT_PIN) }
    }

    fun enterPassword(password: String) {
        act {
            val asked = screen.value as? DeviceScreen.EnterPassword ?: return@act
            val home = homeOf(asked.face.id) ?: return@act
            screen.value = asked.copy(isChecking = true, problem = null)
            when (val answer = device.openWithPassword(home, password)) {
                DeviceAnswer.Done -> {
                    opening = asked.face
                    screen.value = DeviceScreen.ChoosePin(asked.face.firstName, isNewPerson = false)
                }

                is DeviceAnswer.Failed -> {
                    screen.value =
                        asked.copy(
                            isOnline = online.value,
                            isChecking = false,
                            problem = answer.error.asPasswordProblem(),
                        )
                }

                is DeviceAnswer.WrongPin,
                DeviceAnswer.PasswordNeeded,
                DeviceAnswer.CantTell,
                DeviceAnswer.WontOpen,
                is DeviceAnswer.PinNeeded,
                is DeviceAnswer.AlreadyHere,
                DeviceAnswer.UnsentChanges,
                DeviceAnswer.NotNow,
                -> {
                    screen.value = people(PeopleNotice.CouldNotOpen(asked.face.firstName))
                }
            }
        }
    }

    /** Opens the screens that reset the password being asked for. */
    fun forgotPassword() {
        act {
            val asked = screen.value as? DeviceScreen.EnterPassword ?: return@act
            val home = homeOf(asked.face.id) ?: return@act
            if (device.startReset(home) != DeviceAnswer.Done) {
                screen.value = people(PeopleNotice.CouldNotOpen(asked.face.firstName))
                return@act
            }
            opening = asked.face
            screen.value =
                DeviceScreen.ResetPassword(
                    password = asked.copy(problem = null),
                    email = device.person()?.email.orEmpty(),
                )
        }
    }

    /** The reset screens have a new password, which signs them in: only a new PIN is left to choose. */
    fun passwordReset() {
        act {
            val asked = screen.value as? DeviceScreen.ResetPassword ?: return@act
            when (val answer = device.finishReset()) {
                DeviceAnswer.Done -> {
                    screen.value = DeviceScreen.ChoosePin(asked.password.face.firstName, isNewPerson = false)
                }

                is DeviceAnswer.Failed -> {
                    leaveReset(asked, answer.error.asPasswordProblem())
                }

                DeviceAnswer.CantTell, DeviceAnswer.WontOpen, DeviceAnswer.NotNow, DeviceAnswer.PasswordNeeded,
                DeviceAnswer.UnsentChanges, is DeviceAnswer.WrongPin, is DeviceAnswer.PinNeeded,
                is DeviceAnswer.AlreadyHere,
                -> {
                    leaveReset(asked)
                }
            }
        }
    }

    private suspend fun leaveReset(
        asked: DeviceScreen.ResetPassword,
        problem: PasswordProblem? = null,
    ) {
        val _ = device.cancelSignIn()
        screen.value = asked.password.copy(isOnline = online.value, problem = problem)
    }

    /** A PIN changed on another device has to reach this one, though the profile it belongs to isn't open. */
    private suspend fun followPin(wait: PinWait) {
        when (wait) {
            PinWait.Over -> {
                device.stopLooking()
            }

            is PinWait.Once -> {
                if (hasNewPin(wait.id)) sayPinIsNew(wait.id)
            }

            is PinWait.UntilNew -> {
                while (!hasNewPin(wait.id)) delay(LOOK_AGAIN_AFTER)
                sayPinIsNew(wait.id)
            }
        }
    }

    private suspend fun hasNewPin(id: String) = homeOf(id)?.let { device.lookForNewPin(it) } == true

    private fun sayPinIsNew(id: String) {
        // Whatever they are in the middle of answers for itself.
        if (isActing) return
        when (val now = screen.value) {
            is DeviceScreen.EnterPin -> {
                if (now.face.id == id) screen.value = now.copy(problem = null, isNewPin = true)
            }

            is DeviceScreen.EnterPassword -> {
                if (now.face.id != id) return
                if (isPasswordToAdd) {
                    screen.value = people()
                    addSomeone()
                } else {
                    screen.value = DeviceScreen.EnterPin(now.face, isNewPin = true)
                }
            }

            DeviceScreen.Library, is DeviceScreen.Opening, is DeviceScreen.People, is DeviceScreen.ResetPassword,
            is DeviceScreen.SignIn, is DeviceScreen.FinishSignIn, is DeviceScreen.MakePin, is DeviceScreen.ChoosePin,
            -> {
                return
            }
        }
    }

    // endregion

    // region Someone new, and a new PIN

    /**
     * The sign-in screens have signed someone in. On [DeviceScreen.MakePin] it asks whether there is a PIN by now, and
     * leaves that screen up while there isn't.
     */
    fun signedIn() {
        act {
            val now = screen.value
            val waiting = now as? DeviceScreen.MakePin
            if (waiting == null && now !is DeviceScreen.SignIn && now !is DeviceScreen.FinishSignIn) return@act
            if (waiting == null) screen.value = DeviceScreen.FinishSignIn(isChecking = true)
            val person = device.person()
            when (val answer = device.finishSignIn()) {
                is DeviceAnswer.PinNeeded -> {
                    screen.value =
                        if (device.canChoosePin()) {
                            DeviceScreen.ChoosePin(firstNameOf(person?.name.orEmpty()), isNewPerson = true)
                        } else {
                            DeviceScreen.MakePin(
                                ProfileFace(
                                    id = answer.home.faceId,
                                    name = person?.name.orEmpty(),
                                    userId = person?.userId.orEmpty(),
                                ),
                            )
                        }
                }

                is DeviceAnswer.AlreadyHere -> {
                    faceOf(answer.home)?.let { askToLetIn(answer.home, it, isAlreadyHere = true) }
                }

                is DeviceAnswer.Failed -> {
                    screen.value = waiting ?: DeviceScreen.FinishSignIn(isOffline = answer.error.isNoServer())
                }

                DeviceAnswer.CantTell, DeviceAnswer.NotNow -> {
                    screen.value = waiting ?: DeviceScreen.FinishSignIn()
                }

                DeviceAnswer.Done -> {}

                is DeviceAnswer.WrongPin,
                DeviceAnswer.PasswordNeeded,
                DeviceAnswer.WontOpen,
                DeviceAnswer.UnsentChanges,
                -> {
                    screen.value = DeviceScreen.FinishSignIn()
                }
            }
        }
    }

    /** A new PIN as typed: the first time it is asked for again, and the second time it is saved. */
    fun choosePin(pin: String) {
        val asked = screen.value as? DeviceScreen.ChoosePin ?: return
        if (isActing || !isPin(pin)) return
        val first = firstPin
        when {
            first == null -> {
                firstPin = pin
                screen.value = asked.copy(isSecondTime = true, problem = null)
            }

            first != pin -> {
                startPinAgain(asked, NewPinProblem.DIFFERENT)
            }

            else -> {
                savePin(asked, pin)
            }
        }
    }

    // endregion

    /** The system's or the screen's Back. False when nothing is behind this screen, so the app itself steps back. */
    fun back(): Boolean {
        val now = screen.value
        if (isActing) return now !is DeviceScreen.Library
        when (now) {
            DeviceScreen.Library, is DeviceScreen.Opening -> {
                return false
            }

            is DeviceScreen.People -> {
                if (now.question == null) return false
                answerNo()
            }

            is DeviceScreen.EnterPin -> {
                screen.value = people()
            }

            is DeviceScreen.EnterPassword -> {
                screen.value =
                    if (now.reason == PasswordReason.FORGOT_PIN) DeviceScreen.EnterPin(now.face) else people()
            }

            is DeviceScreen.ResetPassword -> {
                act { leaveReset(now) }
            }

            is DeviceScreen.SignIn, is DeviceScreen.FinishSignIn, is DeviceScreen.MakePin -> {
                stopSigningIn()
            }

            is DeviceScreen.ChoosePin -> {
                backFromNewPin(now)
            }
        }
        return true
    }

    /** "Stop adding", from the question on [DeviceScreen.ChoosePin]. */
    fun stopAdding() {
        val name = (screen.value as? DeviceScreen.ChoosePin)?.takeIf { it.asksToStop }?.firstName ?: return
        stopSigningIn(PeopleNotice.NotAdded(name))
    }

    fun keepAdding() {
        screen.update { if (it is DeviceScreen.ChoosePin) it.copy(asksToStop = false) else it }
    }

    private fun backFromNewPin(now: DeviceScreen.ChoosePin) {
        when {
            now.asksToStop -> keepAdding()
            now.isSecondTime -> startPinAgain(now, problem = null)
            now.isNewPerson -> screen.value = now.copy(asksToStop = true)
            else -> stopSigningIn()
        }
    }

    private fun startPinAgain(
        asked: DeviceScreen.ChoosePin,
        problem: NewPinProblem?,
    ) {
        firstPin = null
        screen.value = asked.copy(isSecondTime = false, isSaving = false, problem = problem)
    }

    private fun savePin(
        asked: DeviceScreen.ChoosePin,
        pin: String,
    ) {
        act {
            screen.value = asked.copy(isSaving = true, problem = null)
            when (val answer = device.choosePin(pin)) {
                DeviceAnswer.Done -> {
                    firstPin = null
                }

                is DeviceAnswer.Failed -> {
                    val problem = if (answer.error.isNoServer()) NewPinProblem.NO_SERVER else NewPinProblem.OTHER
                    startPinAgain(asked, problem)
                }

                is DeviceAnswer.WrongPin,
                DeviceAnswer.PasswordNeeded,
                DeviceAnswer.CantTell,
                DeviceAnswer.WontOpen,
                is DeviceAnswer.PinNeeded,
                is DeviceAnswer.AlreadyHere,
                DeviceAnswer.UnsentChanges,
                DeviceAnswer.NotNow,
                -> {
                    startPinAgain(asked, NewPinProblem.OTHER)
                }
            }
        }
    }

    private fun stopSigningIn(notice: PeopleNotice? = null) {
        act {
            firstPin = null
            opening = null
            if (device.cancelSignIn() == DeviceAnswer.Done) screen.value = people(notice)
        }
    }

    private suspend fun startAdding(withNewAccount: Boolean): DeviceAnswer {
        opening = null
        firstPin = null
        val staying = staying()
        return device.startAdding().also {
            if (it == DeviceAnswer.Done) screen.value = DeviceScreen.SignIn(staying, withNewAccount)
        }
    }

    /** Whoever was listening last, as the sign-in screen names them. */
    private suspend fun staying(): String =
        firstNameOf((device.person() ?: device.profiles().singleOrNull()?.person)?.name.orEmpty())

    private fun remove(question: PeopleQuestion.Remove) {
        act {
            val home = homeOf(question.face.id) ?: return@act
            screen.value = people(question.copy(isRemoving = true))
            isRemoving = true
            try {
                when (device.remove(home, evenIfUnsent = question.losesChanges)) {
                    DeviceAnswer.Done -> {
                        if (device.stage.value == DeviceStage.List) {
                            screen.value = people(PeopleNotice.Removed(question.face.firstName))
                        }
                    }

                    DeviceAnswer.UnsentChanges -> {
                        screen.value = people(question.copy(losesChanges = true))
                    }

                    is DeviceAnswer.WrongPin,
                    DeviceAnswer.PasswordNeeded,
                    DeviceAnswer.CantTell,
                    DeviceAnswer.WontOpen,
                    is DeviceAnswer.PinNeeded,
                    is DeviceAnswer.AlreadyHere,
                    is DeviceAnswer.Failed,
                    DeviceAnswer.NotNow,
                    -> {
                        screen.value = people()
                    }
                }
            } finally {
                isRemoving = false
            }
        }
    }

    private fun askPassword(
        home: ProfileHome,
        reason: PasswordReason,
        isToAdd: Boolean = false,
    ) {
        isPasswordToAdd = isToAdd
        faceOf(home)?.let { screen.value = DeviceScreen.EnterPassword(it, reason, isOnline = online.value) }
    }

    private fun people(
        notice: PeopleNotice? = null,
        question: PeopleQuestion? = null,
    ) = DeviceScreen.People(
        faces = faces(),
        offersNewAccount = device.server()?.takesNewAccounts == true,
        notice = notice,
        question = question,
        lastId = device.last().faceId,
        asksForPins = device.profiles().any { !device.opensWithoutPin(it.home) },
    )

    private fun people(question: PeopleQuestion) = people(notice = null, question = question)

    private fun faces(): List<ProfileFace> {
        val listed = device.profiles()
        val sharedNames =
            listed
                .mapNotNull { it.person }
                .groupingBy { firstNameOf(it.name).lowercase() }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        return listed.map { it.asFace(sharedNames, photoOf(it)) }
    }

    private fun photoOf(listed: ListedProfile): FacePhoto? =
        device.photoOf(listed)?.let { FacePhoto(path = it.toString(), frame = listed.photo?.frame) }

    private fun faceOf(home: ProfileHome) = faces().firstOrNull { it.id == home.faceId }

    private fun shownFace(id: String): ProfileFace? {
        val list = screen.value as? DeviceScreen.People
        return if (list == null || isActing) null else list.faces.firstOrNull { it.id == id }
    }

    private fun homeOf(id: String) = device.profiles().firstOrNull { it.home.faceId == id }?.home

    /** One thing at a time: whatever is asked meanwhile was asked of a screen that is on its way out. */
    private fun act(work: suspend () -> Unit) {
        if (isActing) return
        isActing = true
        val _ = scope.launch { acting(work) }
    }

    private suspend fun <T> acting(work: suspend () -> T): T {
        isActing = true
        try {
            return work().also { showWhereItEnded() }
        } finally {
            isActing = false
        }
    }

    /** What was asked for may have failed after the device had moved on from the screen it was asked on. */
    private fun showWhereItEnded() {
        when (device.stage.value) {
            is DeviceStage.Library -> {
                screen.value = DeviceScreen.Library
            }

            DeviceStage.List -> {
                val now = screen.value
                val isBeforeSigningIn =
                    now is DeviceScreen.People || now is DeviceScreen.EnterPin || now is DeviceScreen.EnterPassword
                if (!isBeforeSigningIn) screen.value = people()
            }

            DeviceStage.Moving, is DeviceStage.SigningIn -> {}
        }
    }
}

/** What a screen wants to know about a PIN changed elsewhere. */
private sealed interface PinWait {
    /** Nothing any more: nobody is being let in. */
    data object Over : PinWait

    /** Whether [id]'s has changed, before they type it. */
    data class Once(
        val id: String,
    ) : PinWait

    /** When [id]'s changes: that would let them in without a password. */
    data class UntilNew(
        val id: String,
    ) : PinWait
}

/** Null while the screen is on its way somewhere, or has a graph of its own open. */
private val DeviceScreen.pinWait: PinWait?
    get() =
        when (this) {
            is DeviceScreen.People -> PinWait.Over

            is DeviceScreen.EnterPin -> PinWait.Once(face.id)

            is DeviceScreen.EnterPassword -> PinWait.UntilNew(face.id)

            DeviceScreen.Library, is DeviceScreen.Opening, is DeviceScreen.ResetPassword, is DeviceScreen.SignIn,
            is DeviceScreen.FinishSignIn, is DeviceScreen.MakePin, is DeviceScreen.ChoosePin,
            -> null
        }

private fun ListedProfile.asFace(
    sharedNames: Set<String>,
    photo: FacePhoto?,
) = ProfileFace(
    id = home.faceId,
    name = person?.name.orEmpty(),
    userId = person?.userId.orEmpty(),
    email = person?.takeIf { firstNameOf(it.name).lowercase() in sharedNames }?.email,
    needsSignIn = isBroken,
    photo = photo,
)

private val ProfileHome.faceId: String
    get() =
        when (this) {
            ProfileHome.Original -> "original"
            is ProfileHome.Own -> id.value
        }

internal fun AppError.isNoServer() =
    this is TransportError.NetworkUnavailable || this is TransportError.Timeout || this is TransportError.Server5xx

internal fun AppError.asPasswordProblem() =
    when {
        this is AuthError.InvalidCredentials || this is ProfileError.WrongPassword -> PasswordProblem.WRONG
        this is AuthError.RateLimited -> PasswordProblem.TOO_MANY_TRIES
        isNoServer() -> PasswordProblem.NO_SERVER
        else -> PasswordProblem.OTHER
    }
