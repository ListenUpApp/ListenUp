import SwiftUI
import Shared

/// One trip from a search result to its row. It is good for one landing: a page that is rebuilt, or shown again by
/// going back, finds it used and leaves the listener where they are.
///
/// A class, so the copy in a navigation path and the copy in a view are the same trip. Destinations leave it out of
/// what they save, so a restored window opens the page without landing again.
final class SettingArrival: Hashable {
    let setting: SettingId
    private(set) var isPending = true

    init(_ setting: SettingId) {
        self.setting = setting
    }

    /// True the first time only.
    func take() -> Bool {
        defer { isPending = false }
        return isPending
    }

    nonisolated static func == (lhs: SettingArrival, rhs: SettingArrival) -> Bool { lhs === rhs }

    nonisolated func hash(into hasher: inout Hasher) { hasher.combine(ObjectIdentifier(self)) }
}

/// How much of a page is there to land on.
enum SettingPageContent: Equatable {
    /// Nothing yet: landing waits.
    case loading
    /// The page is up, but sections that load by themselves are still to come, or never will. Landing gives them a
    /// moment, then settles for what is there.
    case partial
    case ready
}

/// The setting a page has just landed on, and how brightly its row is lit, from 0 to 1.
struct SettingGlow: Equatable {
    let setting: SettingId
    var strength = 0.0
}

extension EnvironmentValues {
    /// The glow on the page around a row; nil when nothing has just been landed on.
    @Entry var settingGlow: SettingGlow?
}

// MARK: - Page

extension View {
    /// Finishes `arrival` on this page, once its rows are there: scrolls to the row, lights it for a moment and moves
    /// VoiceOver to it. A row this page doesn't have changes nothing, now or when it turns up later.
    ///
    /// Put it on the page's `Form` or `List`, or on what switches between loading and it.
    func landsOnSetting(_ arrival: SettingArrival?, content: SettingPageContent = .ready) -> some View {
        modifier(SettingLandingModifier(arrival: arrival, pageContent: content))
    }
}

private struct SettingLandingModifier: ViewModifier {
    let arrival: SettingArrival?
    let pageContent: SettingPageContent

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var glow: SettingGlow?
    /// Room kept free above the row while the page scrolls to it.
    @State private var headroom: CGFloat = 0

    /// Landing starts over when any of these change; what is used up stays used up.
    private struct Attempt: Equatable {
        let arrival: SettingArrival?
        let content: SettingPageContent
    }

    func body(content: Content) -> some View {
        ScrollViewReader { proxy in
            content
                .environment(\.settingGlow, glow)
                .safeAreaPadding(.top, headroom)
                .task(id: Attempt(arrival: arrival, content: pageContent)) { await land(proxy) }
        }
    }

    private func land(_ proxy: ScrollViewProxy) async {
        guard let arrival, pageContent != .loading else { return }
        // The list has to lay its rows out, and the push or the closing search field to settle, before a scroll lands
        // where it aims.
        try? await Task.sleep(for: pageContent == .partial ? SettingLanding.patience : SettingLanding.settling)
        guard !Task.isCancelled, arrival.take() else { return }
        glow = SettingGlow(setting: arrival.setting)
        // A list takes a row to its top or its middle and nowhere between, so the top is moved down while it scrolls.
        headroom = SettingLanding.headroom
        try? await Task.sleep(for: SettingLanding.beat)
        withAnimation(reduceMotion ? nil : .default) { proxy.scrollTo(arrival.setting, anchor: .top) }
        light(1)
        try? await Task.sleep(for: SettingLanding.glow)
        headroom = 0
        light(0)
        try? await Task.sleep(for: SettingLanding.fade)
        // A landing that started meanwhile has its own glow by now.
        if glow?.setting == arrival.setting { glow = nil }
    }

    private func light(_ strength: Double) {
        withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.3)) { glow?.strength = strength }
    }
}

/// The measures of a landing.
enum SettingLanding {
    /// Puts the row in the upper third of a phone's page, with its section's heading still in view above it.
    static let headroom: CGFloat = 120
    /// Long enough for the page to take the headroom in before it scrolls.
    static let beat = Duration.milliseconds(50)
    static let settling = Duration.milliseconds(350)
    static let patience = Duration.seconds(3)
    static let glow = Duration.milliseconds(1_500)
    static let fade = Duration.milliseconds(300)
}

// MARK: - Rows

extension View {
    /// Marks the row Search in Settings leads to for `setting`.
    func settingRow(_ setting: SettingId) -> some View {
        settingFocus(setting)
            .settingHighlight(setting)
            .settingAnchor(setting)
    }

    /// Where the page scrolls for `setting`. Alone only where a setting is a whole section; use `settingRow(_:)` for a
    /// setting that is one row.
    func settingAnchor(_ setting: SettingId) -> some View {
        id(setting)
    }

    /// Lights this row when Search in Settings lands on `setting`: on each row of a setting that has several.
    func settingHighlight(_ setting: SettingId) -> some View {
        modifier(SettingHighlightModifier(setting: setting))
    }

    /// Where VoiceOver goes for `setting`: the heading that names it, for a setting that is a whole section, or the
    /// label of a `DatePicker`, which takes no accessibility modifiers itself.
    func settingFocus(_ setting: SettingId) -> some View {
        modifier(SettingFocusModifier(setting: setting))
            .accessibilityIdentifier(setting.anchor)
    }
}

private struct SettingHighlightModifier: ViewModifier {
    let setting: SettingId
    @Environment(\.settingGlow) private var glow

    func body(content: Content) -> some View {
        content.rowHighlight(glow?.setting == setting ? glow?.strength : nil)
    }
}

private struct SettingFocusModifier: ViewModifier {
    let setting: SettingId
    @Environment(\.settingGlow) private var glow
    @AccessibilityFocusState private var isFocused: Bool

    func body(content: Content) -> some View {
        content
            .accessibilityFocused($isFocused)
            .task(id: glow?.setting == setting) {
                guard glow?.setting == setting else { return }
                // Focus given while the list is still scrolling is taken back when the scroll ends.
                try? await Task.sleep(for: SettingLanding.settling)
                if !Task.isCancelled { isFocused = true }
            }
    }
}
