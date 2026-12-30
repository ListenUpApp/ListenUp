package com.calypsan.listenup.client.presentation.profiles

import com.calypsan.listenup.api.dto.image.ImageFrame

/** A photo on this device that can be drawn without opening anyone's library. */
data class FacePhoto(
    val path: String,
    /** How it sits in its circle; null is the centre crop. */
    val frame: ImageFrame? = null,
    /** Changes with the picture, for whatever remembers drawn ones. */
    val version: String = path,
)

/** One person in the profile list. */
data class ProfileFace(
    /** Names the profile on this device, for [DeviceScreens]. */
    val id: String,
    /** Empty when it isn't known: the profile was found again after its list was lost. */
    val name: String,
    /** Colours the face. Empty when it isn't known. */
    val userId: String,
    /** Only for people who share a first name. */
    val email: String? = null,
    /** Its data won't open: only signing in again brings it back. */
    val needsSignIn: Boolean = false,
    /** Null for their initials. */
    val photo: FacePhoto? = null,
) {
    val firstName: String get() = firstNameOf(name)
}

/** What the app shows, as far as the people on this device go. */
sealed interface DeviceScreen {
    /** The app itself, for whoever's library is open. */
    data object Library : DeviceScreen

    /** On the way from one person to the next: [face], or nobody yet. */
    data class Opening(
        val face: ProfileFace? = null,
    ) : DeviceScreen

    /** "Who's listening?" */
    data class People(
        val faces: List<ProfileFace>,
        val offersNewAccount: Boolean = false,
        val notice: PeopleNotice? = null,
        val question: PeopleQuestion? = null,
        /** The [ProfileFace.id] of whoever was listening last. */
        val lastId: String? = null,
        /** Whether anyone here has to enter a PIN: someone alone may not. */
        val asksForPins: Boolean = false,
    ) : DeviceScreen

    /** The keypad for [face]. */
    data class EnterPin(
        val face: ProfileFace,
        val isChecking: Boolean = false,
        val problem: PinProblem? = null,
        /** They tried to add themselves a second time. */
        val isAlreadyHere: Boolean = false,
        /** Their PIN was changed on another device, and the new one is wanted from now on. */
        val isNewPin: Boolean = false,
    ) : DeviceScreen

    /** The account password of [face], which a new PIN follows. */
    data class EnterPassword(
        val face: ProfileFace,
        val reason: PasswordReason,
        val isOnline: Boolean = true,
        val isChecking: Boolean = false,
        val problem: PasswordProblem? = null,
    ) : DeviceScreen

    /**
     * The screens that reset a forgotten password, for the person asked for it in [password], where Back leads. They
     * end in a sign-in with the new one, and a new PIN.
     */
    data class ResetPassword(
        val password: EnterPassword,
        /** Their account's. Empty when it isn't known, and then they type it. */
        val email: String,
    ) : DeviceScreen

    /** The sign-in screens, for someone new. */
    data class SignIn(
        /** The first name of whoever stays on the device. Empty when it isn't known. */
        val staying: String,
        val startsWithNewAccount: Boolean = false,
    ) : DeviceScreen

    /** The new person has signed in, but whether they already have a PIN couldn't be found out. */
    data class FinishSignIn(
        val isChecking: Boolean = false,
        val isOffline: Boolean = false,
    ) : DeviceScreen

    /**
     * [face] signed in with a code and has no PIN, which others on this device make necessary. No password was typed to
     * prove a new one with, so they make it on the device they approved from, or type the password after all.
     */
    data class MakePin(
        val face: ProfileFace,
    ) : DeviceScreen

    /** A new PIN, typed twice. */
    data class ChoosePin(
        val firstName: String,
        /** Someone being added, rather than someone who forgot theirs. */
        val isNewPerson: Boolean,
        val isSecondTime: Boolean = false,
        val isSaving: Boolean = false,
        val problem: NewPinProblem? = null,
        /** "Stop adding?" is on screen. */
        val asksToStop: Boolean = false,
    ) : DeviceScreen
}

/** Something that has just happened, told on the profile list. */
sealed interface PeopleNotice {
    /** Their library failed to open just now. They can be tried again. */
    data class CouldNotOpen(
        val firstName: String,
    ) : PeopleNotice

    /** Adding them was stopped partway. */
    data class NotAdded(
        val firstName: String,
    ) : PeopleNotice

    /** They signed out, and their library left this device. */
    data class SignedOut(
        val firstName: String,
    ) : PeopleNotice

    /** Someone took them off this device. */
    data class Removed(
        val firstName: String,
    ) : PeopleNotice

    /** Secure storage can't say right now who has a PIN, so nobody can be added. */
    data object CantAddNow : PeopleNotice
}

/** A question over the profile list. */
sealed interface PeopleQuestion {
    val face: ProfileFace

    /** [face] won't open: sign in again? */
    data class SignInAgain(
        override val face: ProfileFace,
    ) : PeopleQuestion

    /** Take [face] off this device? */
    data class Remove(
        override val face: ProfileFace,
        /** Some of what they did offline couldn't be sent, and goes with them. */
        val losesChanges: Boolean = false,
        val isRemoving: Boolean = false,
    ) : PeopleQuestion
}

/** Why the keypad didn't let someone in. */
sealed interface PinProblem {
    /** Not their PIN. */
    data class Wrong(
        val triesLeft: Int,
        /** One more miss then locks the profile until the device is back online. */
        val isOffline: Boolean,
    ) : PinProblem

    /** Secure storage isn't answering. No try was used up. */
    data object CantCheck : PinProblem
}

/** Why only the password will do. */
enum class PasswordReason {
    FORGOT_PIN,
    TOO_MANY_TRIES,

    /** They have no PIN on this device yet, and someone else shares it or is about to. */
    NO_PIN_YET,
}

/** Why a password didn't let someone in. */
enum class PasswordProblem {
    WRONG,
    TOO_MANY_TRIES,

    /** The server can't be reached, though the device may think it is online. */
    NO_SERVER,
    OTHER,
}

/** Why a new PIN wasn't taken. */
enum class NewPinProblem {
    DIFFERENT,
    NO_SERVER,
    OTHER,
}

internal fun firstNameOf(name: String) = name.trim().substringBefore(' ')
