import SwiftUI
@preconcurrency import Shared

/// The photo this device keeps of someone, to draw while their library is closed.
struct FacePhotoValue: Equatable {
    let path: String
    /// How it sits in its circle; nil is the centre crop.
    var frame: ImageFrameValue?
}

/// One person on this device, as a native value: the list re-reads it on every diff.
struct ProfileFaceValue: Identifiable, Equatable {
    let id: String
    /// Empty when it isn't known.
    let name: String
    let firstName: String
    /// Colours the face; empty when it isn't known.
    let userId: String
    /// Only for people who share a first name.
    var email: String?
    /// Only signing in again brings their library back.
    var needsSignIn = false
    /// Nil for their initials.
    var photo: FacePhotoValue?

    /// Never empty.
    var shownName: String { name.isEmpty ? String(localized: "profiles.list_unnamed") : name }

    /// What a question calls them: two people with one first name need the whole of it.
    var questionName: String {
        let short = email == nil ? firstName : name
        return short.isEmpty ? shownName : short
    }

    var initials: String { Initials.of(name) }
}

extension ProfileFaceValue {
    init(_ face: ProfileFace) {
        self.init(
            id: face.id, name: face.name, firstName: face.firstName, userId: face.userId,
            email: face.email, needsSignIn: face.needsSignIn,
            photo: face.photo.map { FacePhotoValue(path: $0.path, frame: ImageFrameValue($0.frame)) }
        )
    }
}

/// `DeviceScreen` as a native value.
enum DeviceScreenValue: Equatable {
    /// The open library, which the window draws.
    case library
    case opening(ProfileFaceValue?)
    case people(PeopleValue)
    case enterPin(EnterPinValue)
    case enterPassword(EnterPasswordValue)
    case resetPassword(email: String)
    case signIn(staying: String, startsWithNewAccount: Bool)
    case finishSignIn(isChecking: Bool, isOffline: Bool)
    /// Signed in with a code, they still have to make a PIN on the device they approved from.
    case makePin(ProfileFaceValue)
    case choosePin(ChoosePinValue)

    /// Which screen it is, whatever it says: moving from one to another fades, a change within one doesn't.
    var step: Int {
        switch self {
        case .library, .opening: 0
        case .people: 1
        case .enterPin: 2
        case .enterPassword: 3
        case .signIn: 4
        case .finishSignIn: 5
        case .choosePin: 6
        case .resetPassword: 7
        case .makePin: 8
        }
    }
}

struct PeopleValue: Equatable {
    var faces: [ProfileFaceValue]
    var offersNewAccount = false
    var notice: PeopleNoticeValue?
    var question: PeopleQuestionValue?
    /// The face of whoever was listening last.
    var lastId: String?
    /// Whether anyone here has to enter a PIN.
    var asksForPins = false
}

enum PeopleNoticeValue: Equatable {
    case couldNotOpen(String)
    case notAdded(String)
    case signedOut(String)
    case removed(String)
    case cantAddNow

    /// Something went wrong, rather than something was done.
    var isFailure: Bool {
        switch self {
        case .couldNotOpen, .cantAddNow: true
        case .notAdded, .signedOut, .removed: false
        }
    }

    var text: String {
        let device = DeviceNoun.current
        return switch self {
        case .couldNotOpen(""): String(localized: "profiles.notice_not_opened_unnamed")
        case .couldNotOpen(let name): String(localized: .profilesNoticeNotOpened(name))
        case .notAdded(let name): String(localized: .profilesNoticeNotAdded(name))
        case .signedOut(let name): String(localized: .profilesNoticeSignedOut(name, device))
        case .removed(let name): String(localized: .profilesNoticeRemoved(name, device))
        case .cantAddNow: String(localized: .profilesNoticeCantAdd(device))
        }
    }
}

enum PeopleQuestionValue: Equatable {
    case signInAgain(ProfileFaceValue)
    case remove(ProfileFaceValue, losesChanges: Bool, isRemoving: Bool)

    /// Whether it still waits for an answer.
    var isAsked: Bool {
        if case .remove(_, _, let isRemoving) = self { !isRemoving } else { true }
    }
}

struct EnterPinValue: Equatable {
    var face: ProfileFaceValue
    var isChecking = false
    var problem: PinProblemValue?
    var isAlreadyHere = false
    /// Their PIN was changed on another device.
    var isNewPin = false
}

enum PinProblemValue: Hashable {
    case wrong(triesLeft: Int, isOffline: Bool)
    /// Secure storage isn't answering.
    case cantCheck
}

struct EnterPasswordValue: Equatable {
    var face: ProfileFaceValue
    var reason: PasswordReasonValue
    var isOnline = true
    var isChecking = false
    var problem: PasswordProblemValue?
}

enum PasswordReasonValue: Equatable { case forgotPin, tooManyTries, noPinYet }

enum PasswordProblemValue: Equatable {
    case wrong, tooManyTries, noServer, other

    var text: String {
        switch self {
        case .wrong: String(localized: "profiles.password_wrong")
        case .tooManyTries: String(localized: "profiles.password_too_many")
        case .noServer: String(localized: "profiles.password_no_server")
        case .other: String(localized: "profiles.password_failed")
        }
    }
}

struct ChoosePinValue: Equatable {
    var firstName: String
    var isNewPerson: Bool
    var isSecondTime = false
    var isSaving = false
    var problem: NewPinProblemValue?
    var asksToStop = false
}

enum NewPinProblemValue: Equatable {
    case different, noServer, other

    var text: String {
        switch self {
        case .different: String(localized: "profiles.new_pin_different")
        case .noServer: String(localized: "profiles.new_pin_no_server")
        case .other: String(localized: "profiles.new_pin_failed")
        }
    }
}

/// What to call this device in a sentence.
enum DeviceNoun {
    #if os(tvOS)
    static var current: String { String(localized: "profiles.device_tv") }
    #else
    static var current: String { isPad ? "iPad" : "iPhone" }

    static var isPad: Bool { UIDevice.current.userInterfaceIdiom == .pad }
    #endif
}

// MARK: - From the shared types

extension DeviceScreenValue {
    init(_ screen: any DeviceScreen) {
        switch screen.sealedType() {
        case .library: self = .library
        case .opening(let type): self = .opening(type.value.face.map { ProfileFaceValue($0) })
        case .people(let type): self = .people(PeopleValue(type.value))
        case .enterPin(let type):
            let value = type.value
            self = .enterPin(EnterPinValue(
                face: ProfileFaceValue(value.face), isChecking: value.isChecking,
                problem: value.problem.map { PinProblemValue($0) }, isAlreadyHere: value.isAlreadyHere,
                isNewPin: value.isNewPin
            ))
        case .enterPassword(let type):
            let value = type.value
            self = .enterPassword(EnterPasswordValue(
                face: ProfileFaceValue(value.face), reason: PasswordReasonValue(value.reason),
                isOnline: value.isOnline, isChecking: value.isChecking,
                problem: value.problem.map { PasswordProblemValue($0) }
            ))
        case .resetPassword(let type): self = .resetPassword(email: type.value.email)
        case .signIn(let type):
            self = .signIn(staying: type.value.staying, startsWithNewAccount: type.value.startsWithNewAccount)
        case .finishSignIn(let type):
            self = .finishSignIn(isChecking: type.value.isChecking, isOffline: type.value.isOffline)
        case .makePin(let type): self = .makePin(ProfileFaceValue(type.value.face))
        case .choosePin(let type):
            let value = type.value
            self = .choosePin(ChoosePinValue(
                firstName: value.firstName, isNewPerson: value.isNewPerson, isSecondTime: value.isSecondTime,
                isSaving: value.isSaving, problem: value.problem.map { NewPinProblemValue($0) },
                asksToStop: value.asksToStop
            ))
        }
    }
}

extension PeopleValue {
    init(_ people: DeviceScreenPeople) {
        self.init(
            faces: people.faces.map { ProfileFaceValue($0) }, offersNewAccount: people.offersNewAccount,
            notice: people.notice.map { PeopleNoticeValue($0) },
            question: people.question.map { PeopleQuestionValue($0) }, lastId: people.lastId,
            asksForPins: people.asksForPins
        )
    }
}

extension PeopleNoticeValue {
    init(_ notice: any PeopleNotice) {
        self = switch notice.sealedType() {
        case .couldNotOpen(let type): .couldNotOpen(type.value.firstName)
        case .notAdded(let type): .notAdded(type.value.firstName)
        case .signedOut(let type): .signedOut(type.value.firstName)
        case .removed(let type): .removed(type.value.firstName)
        case .cantAddNow: .cantAddNow
        }
    }
}

extension PeopleQuestionValue {
    init(_ question: any PeopleQuestion) {
        self = switch question.sealedType() {
        case .signInAgain(let type): .signInAgain(ProfileFaceValue(type.value.face))
        case .remove(let type):
            .remove(
                ProfileFaceValue(type.value.face), losesChanges: type.value.losesChanges,
                isRemoving: type.value.isRemoving
            )
        }
    }
}

extension PinProblemValue {
    init(_ problem: any PinProblem) {
        self = switch problem.sealedType() {
        case .wrong(let type): .wrong(triesLeft: Int(type.value.triesLeft), isOffline: type.value.isOffline)
        case .cantCheck: .cantCheck
        }
    }
}

extension PasswordReasonValue {
    init(_ reason: PasswordReason) {
        self = switch reason {
        case .forgotPin: .forgotPin
        case .tooManyTries: .tooManyTries
        case .noPinYet: .noPinYet
        }
    }
}

extension PasswordProblemValue {
    init(_ problem: PasswordProblem) {
        self = switch problem {
        case .wrong: .wrong
        case .tooManyTries: .tooManyTries
        case .noServer: .noServer
        case .other: .other
        }
    }
}

extension NewPinProblemValue {
    init(_ problem: NewPinProblem) {
        self = switch problem {
        case .different: .different
        case .noServer: .noServer
        case .other: .other
        }
    }
}
