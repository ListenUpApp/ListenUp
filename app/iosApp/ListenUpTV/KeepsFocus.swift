import SwiftUI
import UIKit

/// Where the focus of a page belongs when what had it is gone.
///
/// A page stays alive under the page opened from it, and its covers change there: a book that is started leaves
/// "Pick Something New" for "Continue Listening". Coming back, tvOS gives the focus to whatever had it, even if that
/// was taken away meanwhile. Nothing is lifted then, and no press leads anywhere.
struct FocusPlace<ID: Hashable>: Equatable {
    /// What has the focus, or had it last.
    private(set) var id: ID?
    /// Whether that is gone from the page, and nothing on it has had the focus since.
    private(set) var isGone = false
    /// What can take its place, the nearest first.
    private(set) var standIns: [ID] = []
    /// The row it was in when it went.
    private var row: [ID] = []

    /// - Parameter id: Nil for something the page doesn't count, such as the keyboard. Once they went there themselves, it
    ///   is no matter what becomes of the page's covers. tvOS goes there as well, to open a page or the sidebar.
    mutating func moved(to id: ID?, byPress: Bool) {
        if id != nil || byPress { self = FocusPlace(id: id) }
    }

    /// It may come back: a list that loads again is empty for a moment.
    mutating func rowsChanged(from before: [[ID]], to rows: [[ID]]) {
        guard let id else { return }
        let here = rows.joined()
        guard !here.contains(id) else { return self = FocusPlace(id: id) }
        if !isGone { row = before.first { $0.contains(id) } ?? [] }
        isGone = true
        let index = row.firstIndex(of: id) ?? 0
        let next = row[index...].first(where: here.contains)
        let previous = row[..<index].last(where: here.contains)
        standIns = [next, previous, here.first].compactMap(\.self)
    }
}

extension FocusPlace {
    init(id: ID?) { self.id = id }
}

/// Never leaves a page without the focus, and never moves it while what has it is still there.
private struct KeepsFocus<ID: Hashable>: ViewModifier {
    @FocusState.Binding var focused: ID?
    let rows: [[ID]]

    @Environment(\.isInFront) private var isInFront
    @State private var place = FocusPlace<ID>()
    /// Whether a press on the remote moved the focus, and the page has yet to hear where to.
    @State private var isPressed = false
    /// Whether they are on their way back to the page. Where tvOS puts the focus then is not what they chose.
    @State private var isReturning = false
    /// Whether tvOS has put it somewhere since. That is only once the page above has slid away.
    @State private var hasLanded = false
    @State private var isPlacing = false
    /// What tvOS had in focus when it was on the page.
    @State private var held = HeldItem()
    /// Counts the moves of the focus while what had it is gone.
    @State private var moves = 0

    /// Whatever can take the focus from the page, or give it back.
    private struct Moment: Equatable {
        let place: FocusPlace<ID>
        let isInFront: Bool
        let moves: Int
    }

    func body(content: Content) -> some View {
        content
            .onReceive(NotificationCenter.default.publisher(for: UIFocusSystem.didUpdateNotification)) { update in
                let context = update.userInfo?[UIFocusSystem.focusUpdateContextUserInfoKey] as? UIFocusUpdateContext
                // Only a press on the remote has a heading. The system moves the focus without one.
                isPressed = context.map { !$0.focusHeading.isEmpty } ?? false
                if isPressed { isReturning = false }
                if isInFront, context?.nextFocusedItem != nil { hasLanded = true }
                if place.isGone, !isPlacing { moves += 1 }
            }
            .onChange(of: focused) {
                if isPressed || !(isReturning || isPlacing) { place.moved(to: focused, byPress: isPressed) }
                isPressed = false
            }
            .onChange(of: rows) { before, rows in place.rowsChanged(from: before, to: rows) }
            .onChange(of: isInFront) {
                isReturning = isInFront
                hasLanded = false
            }
            .task(id: Moment(place: place, isInFront: isInFront, moves: moves)) { await settle() }
    }

    /// Gives the focus to what stands in for the card that had it. tvOS may say nothing when a card goes, and what
    /// takes its place can't have the focus before it is on screen: so this looks a moment later.
    private func settle() async {
        guard isInFront else { return }
        for _ in 0..<15 where isReturning && !hasLanded {
            guard await pause() else { return }
        }
        guard await pause() else { return }
        guard place.isGone else {
            if isReturning { place.moved(to: focused, byPress: false) }
            isReturning = false
            if focused != nil { held.item = Self.focusedItem }
            return
        }
        guard isReturning || isLost else { return }
        isPlacing = true
        defer { isPlacing = false }
        for standIn in place.standIns {
            focused = standIn
            guard await pause() else { return }
            if focused == standIn {
                isReturning = false
                return place.moved(to: standIn, byPress: false)
            }
        }
    }

    private func pause() async -> Bool {
        try? await Task.sleep(for: .milliseconds(100))
        return !Task.isCancelled
    }

    /// Whether nothing on screen has the focus. For the page it may still be the card that is gone, and for tvOS too: that
    /// keeps the focus until the next press. The sidebar, an alert or the keyboard may have it as well, and keep it.
    private var isLost: Bool {
        if let focused { return !rows.joined().contains(focused) }
        guard let item = Self.focusedItem else { return true }
        return item === held.item || item.frame.isEmpty
    }

    private static var focusedItem: (any UIFocusItem)? {
        UIApplication.shared.connectedScenes.lazy.compactMap { ($0 as? UIWindowScene)?.focusSystem?.focusedItem }.first
    }
}

private final class HeldItem {
    weak var item: (any UIFocusItem)?
}

extension View {
    /// `rows` is everything on the page that `focused` stands for, in order. A grid is one row. The page says when it is
    /// in front with `isInFront`.
    func keepsFocus<ID: Hashable>(_ focused: FocusState<ID?>.Binding, in rows: [[ID]]) -> some View {
        modifier(KeepsFocus(focused: focused, rows: rows))
    }
}

extension EnvironmentValues {
    /// Whether nothing lies over the page: it is in the place they are in, with no page opened from it, and not the
    /// player.
    @Entry var isInFront = false
}
