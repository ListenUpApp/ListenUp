import SwiftUI
@preconcurrency import Shared

/// The open person's own page: changing to somebody else, how they listen, and signing out.
struct YourPage: View {
    let person: ProfileFaceValue
    /// Whether their sign-in has lapsed.
    let isSignedOut: Bool

    private enum Row: Hashable, CaseIterable {
        case signIn, switchProfile, skipBack, skipForward, speed, sleep, rewind, licences, signOut

        var title: String {
            switch self {
            case .signIn: String(localized: "auth.sign_in").titleStyled
            case .switchProfile: String(localized: "profiles.menu_switch").titleStyled
            case .skipBack: String(localized: "tv.skip_back").titleStyled
            case .skipForward: String(localized: "settings.skip_forward").titleStyled
            case .speed: String(localized: "tv.usual_speed").titleStyled
            case .sleep: String(localized: "tv.usual_sleep_timer").titleStyled
            case .rewind: String(localized: "tv.rewind_on_resume").titleStyled
            case .licences: String(localized: "settings.open_source_licenses").titleStyled
            case .signOut: String(localized: "tv.sign_out_of").titleStyled
            }
        }
    }

    @State private var observer = TelevisionSettingsObserver()
    @FocusState private var focused: Row?
    @State private var asksToSignOut = false
    @State private var signingOut = SignOutObserver { IosProfiles.shared.screens.signingOut }
    /// Switching stops the book, so it asks while one plays.
    @State private var asksToSwitch = false
    /// The licences, once they are open.
    @State private var pages: [Row] = []
    @Environment(LibraryPlaces.self) private var places

    private var settings: TelevisionSettings { observer.settings }

    var body: some View {
        NavigationStack(path: $pages) {
            HStack(alignment: .top, spacing: 100) {
                about.frame(width: 520, alignment: .leading)
                rows
            }
            .navigationDestination(for: Row.self) { _ in LicencesPage() }
        }
        .alert(String(localized: "tv.switch_question").titleStyled, isPresented: $asksToSwitch) {
            Button(String(localized: "profiles.menu_switch").titleStyled) { switchProfile() }
            Button(String(localized: "common.cancel"), role: .cancel) {}
        } message: {
            Text(String(localized: "tv.switch_text"))
        }
        .alert(String(localized: .profilesSignOutTitle(person.shownName)).titleStyled, isPresented: $asksToSignOut) {
            if isShared {
                Button(String(localized: "profiles.sign_out_switch").titleStyled) { switchProfile() }
            }
            Button(String(localized: "common.sign_out").titleStyled, role: .destructive) { signingOut.start() }
            Button(String(localized: "common.cancel"), role: .cancel) {}
        } message: {
            Text(signOutText)
        }
        .keepsFocus($focused, in: [Row.allCases.filter { $0 != .signIn || isSignedOut }])
        .environment(\.isInFront, isInFront)
        // The row says that it is at work, and keeps the focus.
        .signOutHost(signingOut, coversPage: false)
    }

    private var isInFront: Bool {
        places.isInFront(nil, at: .person) && pages.isEmpty && !TelevisionPlayer.current.isOpen
    }

    /// Whose page it is, what the row in focus does, and what this television is connected to.
    private var about: some View {
        VStack(alignment: .leading, spacing: 32) {
            FaceView(face: person, size: 200)
            Text(person.shownName).font(.title2.bold()).accessibilityAddTraits(.isHeader)
            if let explanation { Text(explanation).foregroundStyle(.secondary) }
            Spacer()
            VStack(alignment: .leading, spacing: Spacing.xs) {
                if let server = settings.server { Text(String(localized: .tvServerFact(server))) }
                Text(String(localized: .tvAppFact(settings.app)))
                Text(String(localized: "tv.settings_elsewhere"))
            }
            .font(.caption)
            .foregroundStyle(.secondary)
            .accessibilityElement(children: .combine)
        }
        .padding(.top, 100)
    }

    private var rows: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                if isSignedOut { action(.signIn) { TelevisionPlayer.current.isSigningIn = true } }
                action(.switchProfile) {
                    if TelevisionPlayer.isListening { asksToSwitch = true } else { switchProfile() }
                }
                heading(String(localized: "tv.settings_listening"))
                choice(
                    .skipBack, among: observer.skipBackChoices, current: settings.skipBack,
                    name: TelevisionSettings.length(ofSkip:), choose: observer.setSkipBack
                )
                choice(
                    .skipForward, among: observer.skipForwardChoices, current: settings.skipForward,
                    name: TelevisionSettings.length(ofSkip:), choose: observer.setSkipForward
                )
                choice(
                    .speed, among: observer.speedChoices, current: settings.speed,
                    name: { PlaybackPresets.shared.speedLabel(speed: $0) }, choose: observer.setSpeed
                )
                choice(
                    .sleep, among: observer.sleepChoices, current: settings.sleep,
                    name: TelevisionSettings.length(ofSleep:), choose: observer.setSleep
                )
                action(
                    .rewind, value: settings.rewindsOnResume ? String(localized: "tv.on") : String(localized: "tv.off")
                ) { observer.setRewindsOnResume(!settings.rewindsOnResume) }
                heading(String(localized: "tv.this_tv"))
                NavigationLink(value: Row.licences) { SettingLabel(title: Row.licences.title) }
                    .focused($focused, equals: .licences)
                // Still in focus while it is at work, so it says so rather than being disabled.
                action(.signOut, value: signingOut.isBusy ? String(localized: "profiles.checking") : nil) {
                    if !signingOut.isBusy { asksToSignOut = true }
                }
            }
            .padding(.vertical, 40)
        }
        .scrollClipDisabled()
        .focusSection()
    }

    private func heading(_ words: String) -> some View {
        Text(words)
            .font(.headline)
            .foregroundStyle(.secondary)
            .padding(.top, Spacing.xxl)
            .accessibilityAddTraits(.isHeader)
    }

    private func action(_ row: Row, value: String? = nil, act: @escaping () -> Void) -> some View {
        Button(action: act) { SettingLabel(title: row.title, value: value) }.focused($focused, equals: row)
    }

    private func choice<Value: Hashable>(
        _ row: Row, among values: [Value], current: Value, name: @escaping (Value) -> String,
        choose: @escaping (Value) -> Void
    ) -> some View {
        Menu {
            Picker(row.title, selection: Binding { current } set: { choose($0) }) {
                ForEach(values, id: \.self) { Text(name($0)).tag($0) }
            }
            .pickerStyle(.inline)
            .labelsHidden()
        } label: {
            SettingLabel(title: row.title, value: name(current))
        }
        .focused($focused, equals: row)
    }

    /// The words at the left explain the row in focus, so that the rows can stay short.
    private var explanation: String? {
        switch focused {
        case .signIn: String(localized: "tv.cause_auth_session_expired")
        case .switchProfile: String(localized: "tv.switch_text")
        case .skipBack: String(localized: "tv.skip_back_text")
        case .skipForward: String(localized: "tv.skip_forward_text")
        case .speed: String(localized: "settings.speed_used_for_new_books")
        case .sleep: String(localized: "settings.default_timer_hint")
        case .rewind: String(localized: "settings.rewind_a_few_seconds_when")
        case .signOut: signOutText
        case .licences, nil: nil
        }
    }

    private var isShared: Bool { IosProfiles.shared.screens.isShared }

    private var signOutText: String {
        isShared ? String(localized: "tv.sign_out_text_shared") : String(localized: "tv.sign_out_text")
    }

    private func switchProfile() { IosProfiles.shared.screens.switchProfile() }
}

private struct SettingLabel: View {
    let title: String
    var value: String?

    var body: some View {
        HStack {
            Text(title)
            Spacer()
            if let value { Text(value).foregroundStyle(.secondary) }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(title)
        .accessibilityValue(value ?? "")
    }
}
