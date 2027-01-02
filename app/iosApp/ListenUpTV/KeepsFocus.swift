import SwiftUI
import UIKit

/// Where the focus of a page belongs when what had it is gone.
///
/// A page stays alive under the page opened from it, and its covers change there: a book that is started leaves
/// "Pick Something New" for "Continue Listening". Coming back, tvOS gives the focus to whatever had it, even if that
/// was taken away meanwhile. Nothing is lifted then, and no press leads anywhere.
struct FocusPlace<ID: Hashable>: Equatable {
    /// What has the focus, or had it last. Once that is gone, what takes its place.
    private(set) var id: ID?
    /// Whether what had it is gone, and nothing on the page has had it since.
    private(set) var isGone = false

    mutating func moved(to id: ID) {
        self.id = id
        isGone = false
    }

    /// The same place in what is left of its row, or the start of the page once the row is gone too.
    mutating func rowsChanged(from before: [[ID]], to rows: [[ID]]) {
        guard let lost = id, !rows.joined().contains(lost) else { return }
        isGone = true
        let row = before.first { $0.contains(lost) } ?? []
        let left = rows.first { !Set($0).isDisjoint(with: row) }
        id = if let left, let index = row.firstIndex(of: lost) {
            left[min(index, left.count - 1)]
        } else {
            rows.joined().first
        }
    }
}

/// Never leaves a page without the focus, and never moves it while what has it is still there.
private struct KeepsFocus<ID: Hashable>: ViewModifier {
    @FocusState.Binding var focused: ID?
    let rows: [[ID]]

    @Environment(\.isInFront) private var isInFront
    @State private var place = FocusPlace<ID>()
    /// Whether they are on their way back to a page that lost what had the focus.
    @State private var isReturning = false

    func body(content: Content) -> some View {
        content
            .onChange(of: focused) { if let focused, !isReturning { place.moved(to: focused) } }
            .onChange(of: rows) { before, rows in place.rowsChanged(from: before, to: rows) }
            .task(id: place) { await replaceWhatWentInView() }
            .onChange(of: isInFront) { isReturning = isInFront && place.isGone }
            .onReceive(NotificationCenter.default.publisher(for: UIFocusSystem.didUpdateNotification)) { update in
                let context = update.userInfo?[UIFocusSystem.focusUpdateContextUserInfoKey] as? UIFocusUpdateContext
                guard isInFront, let context, let next = context.nextFocusedItem else { return }
                // Only a press on the remote has a heading, and a press goes where they want it.
                if isReturning, !context.focusHeading.isEmpty {
                    isReturning = false
                    if let focused { place.moved(to: focused) }
                }
                // What is gone has no size, and keeps the focus all the same.
                guard isReturning || next.frame.isEmpty else { return }
                isReturning = false
                focused = place.id ?? rows.joined().first
            }
    }

    /// A card that goes while they look at it takes the focus with it, and tvOS says nothing: for the page, it still
    /// has it. What takes its place can't have the focus before it is on screen.
    private func replaceWhatWentInView() async {
        guard place.isGone, isInFront else { return }
        try? await Task.sleep(for: .milliseconds(100))
        guard !Task.isCancelled, let focused, !rows.joined().contains(focused) else { return }
        self.focused = place.id
    }
}

extension View {
    /// `rows` is everything on the page that `focused` stands for, in order. A grid is one row.
    func keepsFocus<ID: Hashable>(_ focused: FocusState<ID?>.Binding, in rows: [[ID]]) -> some View {
        modifier(KeepsFocus(focused: focused, rows: rows))
    }
}

extension EnvironmentValues {
    /// Whether nothing lies over the page: no page opened from it, and not the player.
    @Entry var isInFront = true
}
