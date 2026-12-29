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

    /// The listener went elsewhere on the page first, and stays there.
    func giveUp() { isPending = false }

    nonisolated static func == (lhs: SettingArrival, rhs: SettingArrival) -> Bool { lhs === rhs }

    nonisolated func hash(into hasher: inout Hasher) { hasher.combine(ObjectIdentifier(self)) }
}

/// How much of a page is there to land on.
enum SettingPageContent: Equatable {
    /// Rows are still to come, which could be the one to land on or push it down: landing waits.
    case loading
    /// Every row the page will have is in, less any that failed to load.
    case ready
}

/// The setting a page was opened for, and how brightly its row is lit, from 0 to 1.
struct SettingGlow: Equatable {
    let setting: SettingId
    let strength: Double
}

extension EnvironmentValues {
    /// The glow on the page around a row; nil on a page nobody searched for.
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
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var strength = 0.0
    /// How much of the page shows at once; nil while all of it does, and there is nowhere to scroll.
    @State private var viewport: CGFloat?
    /// The size of the page, behind its bars too; a turned phone or a resized window changes it.
    @State private var pageSize = CGSize.zero
    /// Room kept free below the row as the page starts scrolling to it.
    @State private var room: CGFloat = 0
    /// What the list itself keeps free at its end: `room` is in it once the list has taken it in.
    @State private var listEnd: CGFloat = 0
    /// Whether the listener has scrolled the page since it opened.
    @State private var hasListenerScrolled = false

    /// Landing starts over when any of these change; what is used up stays used up. The text size is one of them
    /// because a task keeps the environment it started with.
    private struct Attempt: Equatable {
        let arrival: SettingArrival?
        let content: SettingPageContent
        let text: DynamicTypeSize
    }

    /// What moves a lit row away from where the page scrolled to.
    private struct PageShape: Equatable {
        let size: CGSize
        let text: DynamicTypeSize
    }

    func body(content: Content) -> some View {
        ScrollViewReader { proxy in
            content
                // There from the page's first frame, unlit: a list doesn't give a row it is already showing a new
                // background, only new colours in the one it has.
                .environment(\.settingGlow, arrival.map { SettingGlow(setting: $0.setting, strength: strength) })
                .safeAreaPadding(.bottom, room)
                .onScrollGeometryChange(for: CGFloat?.self) { geometry in
                    let insets = geometry.contentInsets
                    let height = geometry.containerSize.height - insets.top - insets.bottom
                    return geometry.contentSize.height > height ? height : nil
                } action: { _, viewport in
                    if room == 0 { self.viewport = viewport }
                }
                .onScrollGeometryChange(for: CGFloat.self) { $0.contentInsets.bottom } action: { _, end in
                    listEnd = end
                }
                .onScrollGeometryChange(for: CGSize.self) { $0.containerSize } action: { _, size in pageSize = size }
                .onScrollPhaseChange { _, phase in
                    guard phase == .interacting else { return }
                    hasListenerScrolled = true
                    arrival?.giveUp()
                }
                .task(id: Attempt(arrival: arrival, content: pageContent, text: dynamicTypeSize)) { await land(proxy) }
                .task(id: PageShape(size: pageSize, text: dynamicTypeSize)) { await keepInView(proxy) }
        }
    }

    private func land(_ proxy: ScrollViewProxy) async {
        guard let arrival, pageContent != .loading else { return }
        // The list has to lay its rows out, and the push or the closing search field to settle, before a scroll lands
        // where it aims.
        try? await Task.sleep(for: SettingLanding.settling)
        guard !Task.isCancelled, arrival.take() else { return }
        light(1)
        if let viewport { await scroll(to: arrival.setting, in: viewport, proxy) }
        try? await Task.sleep(for: SettingLanding.glow)
        light(0)
    }

    /// Scrolls to the row again when the page or its text changes size while it is lit: a list keeps its distance from
    /// the top, which is another row once the page is wider or shorter.
    private func keepInView(_ proxy: ScrollViewProxy) async {
        guard let arrival, strength > 0 else { return }
        try? await Task.sleep(for: SettingLanding.settling)
        guard !Task.isCancelled, !hasListenerScrolled, let viewport else { return }
        await scroll(to: arrival.setting, in: viewport, proxy)
    }

    /// Scrolls the row to the upper third, aiming again on the way: a list only guesses how tall the rows it hasn't
    /// drawn yet are, and the first aim can stop short by that much.
    private func scroll(to setting: SettingId, in viewport: CGFloat, _ proxy: ScrollViewProxy) async {
        for pause in SettingLanding.aims where !hasListenerScrolled {
            await aim(at: setting, in: viewport, proxy)
            try? await Task.sleep(for: pause)
        }
    }

    /// A list takes a row to its top or its middle and nowhere between, so the middle is moved up: the room below
    /// counts when the list works out where to go, and is gone before it gets there. Left any longer it would let a row
    /// near the end scroll too far and fall back.
    private func aim(at setting: SettingId, in viewport: CGFloat, _ proxy: ScrollViewProxy) async {
        let end = listEnd
        room = SettingLanding.roomBelow(in: viewport, at: dynamicTypeSize)
        // A busy phone takes a while, and a scroll before then goes to the middle of the page.
        for _ in 0..<SettingLanding.patience {
            try? await Task.sleep(for: SettingLanding.beat)
            if listEnd >= end + room / 2 { break }
        }
        withAnimation(reduceMotion ? nil : .default) { proxy.scrollTo(setting, anchor: .center) }
        await Task.yield()
        room = 0
    }

    private func light(_ strength: Double) {
        withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.3)) { self.strength = strength }
    }
}

/// The measures of a landing.
enum SettingLanding {
    /// The room kept free below the row: half of what shows. None at the accessibility sizes or on a phone on its side,
    /// where one row can fill much of the page and would lose its top under the title: the middle of the page is where
    /// all of it fits.
    static func roomBelow(in viewport: CGFloat, at size: DynamicTypeSize) -> CGFloat {
        size.isAccessibilitySize || viewport < shortPage ? 0 : viewport / 2
    }

    private static let shortPage: CGFloat = 400

    /// Long enough for the page to take the room in before it scrolls, unless the phone is busy.
    static let beat = Duration.milliseconds(50)
    /// How many beats a busy phone gets: a second in all.
    static let patience = 20
    static let settling = Duration.milliseconds(350)
    /// The pause after each aim: the later ones fall inside the scroll, so they read as one movement.
    static let aims = [Duration.milliseconds(100), .milliseconds(150), .zero]
    static let glow = Duration.milliseconds(1_500)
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

    private var isLit: Bool { glow.map { $0.setting == setting && $0.strength > 0 } ?? false }

    func body(content: Content) -> some View {
        content
            .accessibilityFocused($isFocused)
            .task(id: isLit) {
                guard isLit else { return }
                // Focus given while the list is still scrolling is taken back when the scroll ends.
                try? await Task.sleep(for: SettingLanding.settling)
                if !Task.isCancelled { isFocused = true }
            }
    }
}
