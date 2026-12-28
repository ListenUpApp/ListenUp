import Foundation

/// What the steps between one person and the next say, on every Apple device.

extension EnterPinValue {
    var prompt: String {
        if isNewPin { return String(localized: "profiles.pin_is_new") }
        return isAlreadyHere
            ? String(localized: .profilesPinAlreadyHere(DeviceNoun.current)) : String(localized: "profiles.pin_prompt")
    }

    var problemText: String? {
        guard case .wrong(let triesLeft, let isOffline) = problem else { return nil }
        if triesLeft > 1 { return String(localized: .profilesPinWrong(Int32(triesLeft))) }
        return isOffline
            ? String(localized: "profiles.pin_wrong_last_offline") : String(localized: "profiles.pin_wrong_last")
    }
}

extension EnterPasswordValue {
    private var name: String { face.firstName }

    var title: String {
        switch reason {
        case .forgotPin: String(localized: "profiles.password_forgot_title")
        case .tooManyTries: String(localized: "profiles.password_locked_title")
        case .noPinYet: String(localized: .profilesPasswordNoPinTitle(name))
        }
    }

    var texts: [String] {
        reason == .noPinYet ? [text] : [text, String(localized: "profiles.password_elsewhere")]
    }

    private var text: String {
        switch reason {
        case .forgotPin: String(localized: .profilesPasswordForgotText(name))
        case .tooManyTries: String(localized: .profilesPasswordLockedText(name))
        case .noPinYet: String(localized: .profilesPasswordNoPinText(name, DeviceNoun.current))
        }
    }

    var offlineTitle: String {
        switch reason {
        case .forgotPin: String(localized: "profiles.forgot_offline_title")
        case .tooManyTries: String(localized: .profilesLockedOfflineTitle(name))
        case .noPinYet: String(localized: .profilesPasswordNoPinTitle(name))
        }
    }

    var offlineTexts: [String] {
        let device = DeviceNoun.current
        switch reason {
        case .forgotPin:
            return [String(localized: .profilesForgotOfflineText(device))]
        case .tooManyTries:
            let whatHelps = [
                String(localized: .profilesLockedOfflineText(name, device)),
                String(localized: .profilesLockedOfflineDo(device))
            ]
            #if os(tvOS)
            return whatHelps
            #else
            return whatHelps + [String(localized: .profilesLockedOfflineSafe(name, device))]
            #endif
        case .noPinYet:
            return [String(localized: "profiles.add_offline")]
        }
    }

    /// Where Back leads.
    var backTitle: String {
        reason == .forgotPin
            ? String(localized: "profiles.back_to_pin") : String(localized: "profiles.back_to_list")
    }
}

extension ChoosePinValue {
    private var greets: Bool { isNewPerson && !firstName.isEmpty }

    var title: String {
        greets ? String(localized: .profilesNewPinWelcome(firstName)) : String(localized: "profiles.new_pin_title")
    }

    var text: String {
        greets ? String(localized: "profiles.new_pin_welcome_text") : String(localized: "profiles.new_pin_text")
    }
}
