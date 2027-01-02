package com.calypsan.listenup.client.data.profile

import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.core.resultWithin
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.SecureStorageUnavailableException
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.files.Path
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

private val logger = KotlinLogging.logger {}

/** After this many failures in a row a profile is taken to be broken, and its owner may sign in to it afresh. */
private const val OPENS_BEFORE_BROKEN = 2

/** How long [SharedDevice.lookForNewPin] waits for the server. Whoever types a PIN meanwhile waits with it. */
private val LOOK_TIMEOUT = 2.seconds

/** How long a library that closes may take to say who was listening. Whoever comes next waits, looking at nothing. */
private val LAST_LOOK_TIMEOUT = 2.seconds

internal val ListedProfile.isBroken get() = failedOpens >= OPENS_BEFORE_BROKEN

/** What the device is showing. */
internal sealed interface DeviceStage {
    /** The library of whoever lives in [home]. */
    data class Library(
        val home: ProfileHome,
    ) : DeviceStage

    /** The profile list. Nobody's profile is open. */
    data object List : DeviceStage

    /**
     * Someone is proving who they are in [home], whose graph is open for the sign-in screens alone. Nothing of a
     * library may show yet, and to everything outside those screens nobody is open.
     */
    data class SigningIn(
        val home: ProfileHome,
    ) : DeviceStage

    /** On the way from one of the others to the next. */
    data object Moving : DeviceStage
}

/** What came of asking [SharedDevice] for something. */
internal sealed interface DeviceAnswer {
    data object Done : DeviceAnswer

    /** Not the PIN. [triesLeft] more may be tried before only the password works. */
    data class WrongPin(
        val triesLeft: Int,
    ) : DeviceAnswer

    /** Only the account's password opens this profile now. */
    data object PasswordNeeded : DeviceAnswer

    /** Secure storage can't be read right now. Nothing changed and no try was used up. */
    data object CantTell : DeviceAnswer

    /** The profile's data would not open. The profile list shows. */
    data object WontOpen : DeviceAnswer

    /** [home] must have a PIN before this can go on. */
    data class PinNeeded(
        val home: ProfileHome,
    ) : DeviceAnswer

    /** The person who signed in already has a profile here, in [home]. */
    data class AlreadyHere(
        val home: ProfileHome,
    ) : DeviceAnswer

    /** This device holds listening or edits the server doesn't have, and it couldn't send them. */
    data object UnsentChanges : DeviceAnswer

    /** The server refused, or could not be asked. [error] says which. */
    data class Failed(
        val error: AppError,
    ) : DeviceAnswer

    /** It doesn't fit what the device is showing by now: a second tap, for example. Nothing changed. */
    data object NotNow : DeviceAnswer
}

/**
 * The one door to every profile on this device. It lives outside Koin, because it closes Koin.
 *
 * One rule holds everything together: **with more than one profile listed, a library opens only after its own PIN or
 * its account's password.** A collection hides a book from the next person only as long as that is true.
 *
 * [scope] belongs to the process: a change of profile closes the screen that asked for it, and must not end with it. A
 * profile that won't open leaves the profile list showing, and so does anything else that fails on the way: see [settle].
 * One that won't *close*, or whose screens won't go, leaves nothing safe to show. That failure is left uncaught: the app
 * stops, and its next start begins from the registry.
 *
 * With [alwaysAsks] the device shows the list to one person too, so it has to know them before their library closes.
 */
internal class SharedDevice(
    private val registry: ProfileRegistry,
    private val graphs: ProfileGraphs,
    private val ui: ProfileUi,
    private val storage: SecureStorage,
    private val eraser: ProfileEraser,
    private val photos: ProfilePhotos,
    private val scope: CoroutineScope,
    openAtStart: ProfileHome?,
    private val alwaysAsks: Boolean = false,
) {
    val stage: StateFlow<DeviceStage>
        field = MutableStateFlow(openAtStart?.let(DeviceStage::Library) ?: DeviceStage.List)

    private val oneAtATime = Mutex()

    /** What [openWithPassword] was given: it proves the new PIN as well. Held until they are in, or give up. */
    private var provenPassword: String? = null

    /**
     * Whose graph [lookForNewPin] keeps open behind the list. Nobody's library: the next to open is this one, once its
     * PIN is right, or it closes first.
     */
    private var lookingAt: ProfileHome? = null

    /** Whether the screens have been told to go and haven't said that they did. */
    private var isLeaving = false

    init {
        scope.launch {
            stage.collectLatest { if (it is DeviceStage.Library && remembersWhoLivesIn(it.home)) follow(it.home) }
        }
    }

    fun profiles(): List<ListedProfile> = registry.profiles()

    /** The file of the photo to draw for [profile], or null to draw their initials. */
    fun photoOf(profile: ListedProfile): Path? = photos.fileOf(profile)

    /** Whoever was listening last. */
    fun last(): ProfileHome = registry.last()

    /** Nothing is kept about someone alone on a device that opens their library by itself, until it closes. */
    private fun remembersWhoLivesIn(home: ProfileHome) =
        alwaysAsks || registry.profiles().size > 1 || listed(home)?.person != null

    /** Keeps the list in step with who is signed in to [home], whose library is open: the app may be killed there. */
    private suspend fun follow(home: ProfileHome) {
        val account = graphs.account()
        combine(account.observePerson(), account.observePhoto(), ::Pair)
            .catch { logger.warn(it) { "Lost sight of who is listening" } }
            .collect { [person, photo] ->
                // In turn with everything else, so that nothing is written back into a home being erased.
                alone(ifItFails = Unit) { if (stage.value == DeviceStage.Library(home)) describe(home, person, photo) }
            }
    }

    private suspend fun describe(
        home: ProfileHome,
        person: ProfilePerson?,
        photo: LibraryPhoto,
    ) {
        // Without anybody, a device that doesn't always ask goes on listing whoever was there last. So does any device
        // with others on it: the list still has to say whose this is, and signing in again needs their address.
        val onlyOne = registry.profiles().size == 1
        if (person != null || (alwaysAsks && onlyOne)) registry.describe(home, person)
        photos.keep(home, photo)
    }

    /** Whoever's profile is open: in their library, or signed in on the way there. */
    suspend fun person(): ProfilePerson? =
        when (stage.value) {
            is DeviceStage.Library, is DeviceStage.SigningIn -> graphs.account().person()
            DeviceStage.List, DeviceStage.Moving -> null
        }

    /** The server someone new would join. */
    fun server(): KnownServer? = registry.server()

    /** Drops someone who was being added when the app stopped. Call once at each start. */
    suspend fun tidyUp() = alone(ifItFails = Unit) { if (stage.value == DeviceStage.List) dropUnfinished() }

    private suspend fun dropUnfinished() {
        val joining = registry.joining() ?: return
        // Stopped just as they were let in, they are already listed and only have to enter their PIN.
        if (listed(joining) == null) eraser.erase(joining)
        registry.markNobodyOpen()
    }

    // region Coming and going

    /** Closes the open library and shows the profile list. */
    suspend fun showList(): DeviceAnswer =
        answer {
            val open = stage.value as? DeviceStage.Library ?: return@answer DeviceAnswer.NotNow
            closeLibrary(open.home)
            showListAround(open.home)
            DeviceAnswer.Done
        }

    /**
     * Asks the server for [home]'s PIN, which may have changed on another device since that library was last open here.
     * True when this device has a different one now. Its graph stays open, ready for the right PIN, until
     * [stopLooking] or whatever opens next.
     */
    suspend fun lookForNewPin(home: ProfileHome): Boolean =
        alone(ifItFails = false) {
            if (!isOnTheList(home)) return@alone false
            val account = look(home) ?: return@alone false
            try {
                val before = lockOf(home).record()
                val _ = withTimeoutOrNull(LOOK_TIMEOUT) { account.refreshPinBehindTheList() }
                val now = lockOf(home).record()
                now != null && now != before
            } catch (e: SecureStorageUnavailableException) {
                logger.warn(e) { "Can't tell whether a PIN has changed" }
                false
            }
        }

    /** Closes what [lookForNewPin] left open. */
    suspend fun stopLooking() = alone(ifItFails = Unit) { closeLookedAt() }

    /** Whether only the account's password opens [home] now. False while secure storage can't tell. */
    suspend fun needsPassword(home: ProfileHome): Boolean =
        try {
            lockOf(home).needsPassword()
        } catch (e: SecureStorageUnavailableException) {
            logger.warn(e) { "Can't tell whether a PIN was tried too often" }
            false
        }

    /** Whether this device has no PIN for [home]. False while secure storage can't tell. */
    suspend fun lacksPin(home: ProfileHome): Boolean = hasPin(home) == false

    /** Opens [home] if [pin] is its PIN. [DeviceAnswer.PinNeeded] when it has none: then only the password does. */
    suspend fun open(
        home: ProfileHome,
        pin: String,
    ): DeviceAnswer =
        answer {
            if (!isOnTheList(home)) return@answer DeviceAnswer.NotNow
            when (val answer = lockOf(home).tryPin(pin)) {
                PinAnswer.Right -> openLibrary(home)
                is PinAnswer.Wrong -> DeviceAnswer.WrongPin(answer.triesLeft)
                PinAnswer.PasswordNeeded -> DeviceAnswer.PasswordNeeded
                PinAnswer.NoPin -> DeviceAnswer.PinNeeded(home)
                PinAnswer.CantTell -> DeviceAnswer.CantTell
            }
        }

    /**
     * Whether [home] opens without its PIN: its person is alone here and was the last to be let in, so that a start of
     * a device that doesn't always ask would open it by itself. Alone because the others were just taken off isn't enough.
     */
    fun opensWithoutPin(home: ProfileHome): Boolean = registry.atStart() == home

    /** Opens [home] if it [opensWithoutPin]. */
    suspend fun openOnlyPerson(home: ProfileHome): DeviceAnswer =
        answer { if (isOnTheList(home) && opensWithoutPin(home)) openLibrary(home) else DeviceAnswer.NotNow }

    /**
     * For a PIN that is forgotten, was tried too often or isn't there: signs [home]'s own person in with their account's
     * [password]. Once done the device is [DeviceStage.SigningIn] and waits for [choosePin].
     */
    suspend fun openWithPassword(
        home: ProfileHome,
        password: String,
    ): DeviceAnswer =
        answer {
            if (!isOnTheList(home)) return@answer DeviceAnswer.NotNow
            val account = tryOpen(home) ?: return@answer DeviceAnswer.WontOpen
            val answer = signInAgain(account, home, password)
            if (answer == DeviceAnswer.Done) stage.value = DeviceStage.SigningIn(home) else graphs.close()
            answer
        }

    /** Opens [home]'s graph for the screens that reset its account's password, and for nothing else. */
    suspend fun startReset(home: ProfileHome): DeviceAnswer =
        answer {
            if (!isOnTheList(home)) return@answer DeviceAnswer.NotNow
            val account = tryOpen(home) ?: return@answer DeviceAnswer.WontOpen
            account.holdTypedPassword()
            show(DeviceStage.SigningIn(home))
            DeviceAnswer.Done
        }

    /**
     * The password has been reset, which ended all of its account's sessions: signs its person in again with the new
     * one. Once done they [choosePin].
     */
    suspend fun finishReset(): DeviceAnswer =
        answer {
            val home = (stage.value as? DeviceStage.SigningIn)?.home ?: return@answer DeviceAnswer.NotNow
            val account = graphs.account()
            val password = account.typedPassword() ?: return@answer DeviceAnswer.PasswordNeeded
            signInAgain(account, home, password)
        }

    /** On [DeviceAnswer.Done] the [password] also proves the new PIN they choose next. */
    private suspend fun signInAgain(
        account: ProfileAccount,
        home: ProfileHome,
        password: String,
    ): DeviceAnswer {
        val email = (account.person() ?: listed(home)?.person)?.email ?: return DeviceAnswer.WontOpen
        return when (val signedIn = account.signIn(email, password)) {
            is AppResult.Success -> {
                provenPassword = password
                DeviceAnswer.Done
            }

            is AppResult.Failure -> {
                DeviceAnswer.Failed(signedIn.error)
            }
        }
    }

    // endregion

    // region Adding someone

    /**
     * Closes whatever is open and gets an empty profile ready for a new person to sign in to. Everyone already here must
     * have a PIN first, since from this moment somebody else may be holding the device.
     */
    suspend fun startAdding(): DeviceAnswer =
        answer {
            val from = stage.value
            if (from !is DeviceStage.Library && from != DeviceStage.List) return@answer DeviceAnswer.NotNow
            whatPinsAreMissing(from)?.let { return@answer it }
            val home = ProfileHome.Own(ProfileId(Uuid.random().toString()))
            registry.markJoining(home)
            if (from is DeviceStage.Library) closeLibrary(from.home) else stage.value = DeviceStage.Moving
            val account = tryOpen(home)
            if (account == null) {
                dropJoining(home)
                return@answer DeviceAnswer.WontOpen
            }
            serverFor(account)?.let { account.startOn(it) }
            account.holdTypedPassword()
            show(DeviceStage.SigningIn(home))
            DeviceAnswer.Done
        }

    /**
     * Goes on once the sign-in screens have signed someone in: into their library, unless they still have to
     * [choosePin] or already have a profile here.
     */
    suspend fun finishSignIn(): DeviceAnswer =
        answer {
            val home = (stage.value as? DeviceStage.SigningIn)?.home ?: return@answer DeviceAnswer.NotNow
            val joining = registry.joining()
            // Signed in with their password for want of a PIN: they need a new one.
            if (joining == null || joining != home) return@answer DeviceAnswer.PinNeeded(home)
            val account = graphs.account()
            val person = account.person() ?: return@answer DeviceAnswer.NotNow
            val already = registry.profiles().firstOrNull { it.person?.userId == person.userId }
            if (already != null && !already.isBroken) {
                dropJoining(joining)
                return@answer DeviceAnswer.AlreadyHere(already.home)
            }
            val refreshed = account.refreshPin()
            if (refreshed is AppResult.Failure) return@answer DeviceAnswer.Failed(refreshed.error)
            when (hasPin(home)) {
                true -> letIn(home, person)
                false -> DeviceAnswer.PinNeeded(home)
                null -> DeviceAnswer.CantTell
            }
        }

    /** Whether whoever is signing in typed the password that [choosePin] needs. */
    fun canChoosePin(): Boolean =
        stage.value is DeviceStage.SigningIn &&
            (provenPassword != null || graphs.account().typedPassword() != null)

    /**
     * Gives the person signing in a new [pin], and lets them in. The password they signed in with proves it is theirs;
     * [DeviceAnswer.PasswordNeeded] when that isn't known any more.
     */
    suspend fun choosePin(pin: String): DeviceAnswer =
        answer {
            val home = (stage.value as? DeviceStage.SigningIn)?.home ?: return@answer DeviceAnswer.NotNow
            val account = graphs.account()
            val person = account.person() ?: return@answer DeviceAnswer.NotNow
            val password = provenPassword ?: account.typedPassword() ?: return@answer DeviceAnswer.PasswordNeeded
            val set = account.setPin(pin, password)
            if (set is AppResult.Failure) return@answer DeviceAnswer.Failed(set.error)
            // Without it here the account has the PIN but this device couldn't store it.
            if (hasPin(home) == true) letIn(home, person) else DeviceAnswer.CantTell
        }

    /** Gives up signing in and shows the profile list. Someone being added leaves nothing behind. */
    suspend fun cancelSignIn(): DeviceAnswer =
        answer {
            val home = (stage.value as? DeviceStage.SigningIn)?.home ?: return@answer DeviceAnswer.NotNow
            val joining = registry.joining()
            if (joining != null && joining == home) {
                dropJoining(joining)
            } else {
                stage.value = DeviceStage.Moving
                provenPassword = null
                leaveScreens()
                graphs.close()
                showTheList()
            }
            DeviceAnswer.Done
        }

    // endregion

    // region Leaving

    /**
     * Signs out whoever's library is open and takes their profile off this device. Everyone else stays. What hasn't
     * reached the server is sent first. If that fails the library stays open as it is, unless [evenIfUnsent].
     */
    suspend fun signOut(evenIfUnsent: Boolean = false): DeviceAnswer =
        answer {
            val open = stage.value as? DeviceStage.Library ?: return@answer DeviceAnswer.NotNow
            val account = graphs.account()
            if (!evenIfUnsent && !account.sendUnsent()) return@answer DeviceAnswer.UnsentChanges
            stage.value = DeviceStage.Moving
            leaveScreens()
            account.server()?.let(registry::rememberServer)
            account.signOut()
            graphs.close()
            forget(open.home)
            DeviceAnswer.Done
        }

    /**
     * Takes [home] off this device from the profile list, which anyone may do: the account and all it has synced stay on
     * the server. What hasn't reached the server is sent first. If that fails nothing is removed, unless [evenIfUnsent].
     */
    suspend fun remove(
        home: ProfileHome,
        evenIfUnsent: Boolean = false,
    ): DeviceAnswer =
        answer {
            if (!isOnTheList(home)) return@answer DeviceAnswer.NotNow
            val account = tryOpen(home)
            if (account != null) {
                if (!account.sendUnsent() && !evenIfUnsent) {
                    graphs.close()
                    return@answer DeviceAnswer.UnsentChanges
                }
                account.signOut()
                graphs.close()
            } else if (!evenIfUnsent) {
                // It can't be asked what it still holds.
                return@answer DeviceAnswer.UnsentChanges
            }
            forget(home)
            DeviceAnswer.Done
        }

    // endregion

    private suspend fun closeLibrary(home: ProfileHome) {
        stage.value = DeviceStage.Moving
        leaveScreens()
        val account = graphs.account()
        // The list has followed both while the library was open. A database too busy to say costs it the last change.
        resultWithin(LAST_LOOK_TIMEOUT) {
            account.person()?.let { it to account.observePhoto().first() }
        }?.let { [person, photo] -> describe(home, person, photo) }
        account.server()?.let(registry::rememberServer)
        graphs.close()
    }

    private suspend fun openLibrary(
        home: ProfileHome,
        isNew: Boolean = false,
    ): DeviceAnswer {
        stage.value = DeviceStage.Moving
        val account = tryOpen(home)
        if (account == null) {
            showListAround(home)
            return DeviceAnswer.WontOpen
        }
        if (isNew) serverFor(account)?.let { account.startOn(it) }
        registry.markOpen(home)
        show(DeviceStage.Library(home))
        return DeviceAnswer.Done
    }

    /**
     * The server a new profile starts on: the device's own, which every profile sees, and only without one the server
     * remembered when a library last closed. That one is out of date if the app stopped after a move.
     */
    private suspend fun serverFor(account: ProfileAccount): KnownServer? = account.server() ?: registry.server()

    /** The graph [home] signed in to becomes the open library. */
    private suspend fun letIn(
        home: ProfileHome,
        person: ProfilePerson,
    ): DeviceAnswer {
        stage.value = DeviceStage.Moving
        provenPassword = null
        leaveScreens()
        if (home is ProfileHome.Own && home == registry.joining()) {
            val broken = registry.profiles().firstOrNull { it.person?.userId == person.userId }
            if (broken == null) {
                registry.add(home, person)
            } else {
                registry.replace(broken.home, home, person)
                eraser.erase(broken.home)
            }
        } else {
            registry.describe(home, person)
        }
        registry.markOpen(home)
        show(DeviceStage.Library(home))
        return DeviceAnswer.Done
    }

    /** Ends an add: whatever was signed in is signed out, its home erased, and the profile list shows. */
    private suspend fun dropJoining(home: ProfileHome.Own) {
        val from = stage.value
        stage.value = DeviceStage.Moving
        if (from is DeviceStage.SigningIn) {
            leaveScreens()
            val account = graphs.account()
            if (account.person() != null) account.signOut()
            graphs.close()
        }
        eraser.erase(home)
        showTheList()
    }

    /** Erases a closed profile. When it was the last, the device starts afresh, signed out. */
    private suspend fun forget(home: ProfileHome) {
        stage.value = DeviceStage.Moving
        val last = registry.profiles().all { it.home == home }
        val fresh = ProfileHome.Own(ProfileId(Uuid.random().toString()))
        // Off the list before its files go: a kill between the two leaves files nobody can reach, not a broken profile.
        if (last) registry.startAfresh(fresh) else registry.remove(home)
        eraser.erase(home)
        if (last) {
            val _ = openLibrary(fresh, isNew = true)
        } else {
            showTheList()
        }
    }

    /** Shows the list with [home] on it. Someone alone may have no PIN, so for them it must not start asking. */
    private suspend fun showListAround(home: ProfileHome) {
        if (opensWithoutPin(home)) show(DeviceStage.List) else showTheList()
    }

    private suspend fun showTheList() {
        registry.markNobodyOpen()
        show(DeviceStage.List)
    }

    private suspend fun show(next: DeviceStage) {
        stage.value = next
        ui.enter(next)
    }

    /** Opens [home]'s graph, or leaves nothing open. */
    @Suppress("SuspendFunSwallowedCancellation") // ensureActive passes on this scope's own; see below
    private suspend fun openGraph(home: ProfileHome): ProfileAccount? =
        try {
            graphs.open(home).apply { labelLibrary() }
        } catch (e: Exception) {
            // A timeout inside the new graph is a cancellation too; only this scope's own ending is passed on.
            currentCoroutineContext().ensureActive()
            logger.error(e) { "Could not open a profile" }
            graphs.close()
            null
        }

    /** [openGraph], or the one already open behind the list. A failure counts towards the profile being broken. */
    private suspend fun tryOpen(home: ProfileHome): ProfileAccount? {
        if (lookingAt == home) {
            lookingAt = null
            return graphs.account()
        }
        closeLookedAt()
        return openGraph(home) ?: null.also { registry.countFailedOpen(home) }
    }

    /** Opens [home] behind the list. A failure doesn't count: nobody asked for their library yet. */
    private suspend fun look(home: ProfileHome): ProfileAccount? {
        if (lookingAt == home) return graphs.account()
        closeLookedAt()
        return openGraph(home)?.also { lookingAt = home }
    }

    private suspend fun closeLookedAt() {
        if (lookingAt == null) return
        lookingAt = null
        graphs.close()
    }

    /** Why nobody can be added yet, or null when everyone here has a PIN. */
    private suspend fun whatPinsAreMissing(from: DeviceStage): DeviceAnswer? {
        // Made on another device, it may not have reached this one.
        if (from is DeviceStage.Library && hasPin(from.home) == false) {
            val _ = graphs.account().refreshPin()
        }
        for (profile in registry.profiles().filterNot { it.isBroken }) {
            when (hasPin(profile.home)) {
                true -> continue
                false -> return DeviceAnswer.PinNeeded(profile.home)
                null -> return DeviceAnswer.CantTell
            }
        }
        return null
    }

    /** Whether this device has [home]'s PIN, or null when it can't tell right now. */
    private suspend fun hasPin(home: ProfileHome): Boolean? =
        try {
            lockOf(home).isSet()
        } catch (e: SecureStorageUnavailableException) {
            logger.warn(e) { "Can't tell whether a profile has a PIN" }
            null
        }

    private fun isOnTheList(home: ProfileHome) = stage.value == DeviceStage.List && listed(home) != null

    private fun listed(home: ProfileHome) = registry.profiles().firstOrNull { it.home == home }

    private fun lockOf(home: ProfileHome) = ProfilePinLock(ProfileSecureStorage(storage, home))

    /** [alone], where a failure is answered with [DeviceAnswer.WontOpen]. */
    private suspend fun answer(work: suspend () -> DeviceAnswer): DeviceAnswer = alone(DeviceAnswer.WontOpen, work)

    /**
     * Runs [work] to its end, after anything already running, whatever becomes of the caller. When it fails the device
     * still ends up showing something, and the caller gets [ifItFails]. Only what stops the app is thrown at them too.
     */
    private suspend fun <T> alone(
        ifItFails: T,
        work: suspend () -> T,
    ): T {
        val done = CompletableDeferred<T>()
        val _ =
            scope
                .launch { done.complete(oneAtATime.withLock { orSettle(ifItFails, work) }) }
                .invokeOnCompletion { cause -> if (cause != null) done.completeExceptionally(cause) }
        return done.await()
    }

    @Suppress("SuspendFunSwallowedCancellation") // ensureActive passes on this scope's own; see below
    private suspend fun <T> orSettle(
        ifItFails: T,
        work: suspend () -> T,
    ): T =
        try {
            work()
        } catch (e: Exception) {
            // A closing graph cancels what is asked of it, which is a failure here; only this scope's own ending is not.
            currentCoroutineContext().ensureActive()
            // Something may still read the graph, so it can't be closed. Never thrown as a cancellation, which stops no app.
            if (isLeaving) throw IllegalStateException("The screens of a profile would not go", e)
            logger.error(e) { "Something failed while the device was ${stage.value}" }
            try {
                settle()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                throw IllegalStateException("A profile would not close", e)
            }
            ifItFails
        }

    /**
     * After a failure: a graph that is still on screen stays open, and any other closes. A device that was on its way
     * shows the list, or opens the library of someone alone whom the list can't name, if it [opensWithoutPin].
     */
    private suspend fun settle() {
        val failedAt = stage.value
        if (failedAt is DeviceStage.Library || failedAt is DeviceStage.SigningIn) return
        lookingAt = null
        graphs.close()
        if (failedAt == DeviceStage.List) return
        provenPassword = null
        noteNobodyOpen()
        val alone = registry.profiles().singleOrNull()
        if (alone != null && alone.person == null && opensWithoutPin(alone.home)) {
            val _ = openLibrary(alone.home)
        } else {
            show(DeviceStage.List)
        }
    }

    /** The list shows even if this can't be written down. The next start tidies up then. */
    @Suppress("SuspendFunSwallowedCancellation") // ensureActive passes on this scope's own
    private suspend fun noteNobodyOpen() =
        try {
            dropUnfinished()
            // Someone alone may have no PIN: see showListAround.
            if (registry.atStart() == null) registry.markNobodyOpen() else Unit
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            logger.warn(e) { "Couldn't note that nobody's library is open" }
        }

    /** Has the screens let go of the open graph. */
    private suspend fun leaveScreens() {
        isLeaving = true
        ui.leave()
        isLeaving = false
    }
}
