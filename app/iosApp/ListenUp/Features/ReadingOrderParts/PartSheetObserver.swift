import Foundation
import Shared

/// Observes `PartSheetViewModel`: one part of a book, how far the listener is with it, and the mark that says they have
/// finished it. The ViewModel is reached through closures, so a test can stand in for it.
@Observable
final class PartSheetObserver {
    /// Nil until the part is read. It stays while the sheet of one that has gone slides away.
    private(set) var part: PartDetails?
    /// The part is in no order any more: the sheet closes.
    private(set) var isGone = false
    var canUndoMark: Bool { takeMarkBack != nil }

    private var takeMarkBack: (() -> Void)?
    private let markFinished: (Bool) -> Void
    private let announce: @MainActor (String) -> Void
    private let bridge = FlowBridge()

    init(
        markFinished: @escaping (Bool) -> Void,
        announce: @escaping @MainActor (String) -> Void = VoiceOverAnnouncement.post
    ) {
        self.markFinished = markFinished
        self.announce = announce
    }

    convenience init(viewModel: PartSheetViewModel) {
        self.init(markFinished: { viewModel.markFinished(isFinished: $0) })
        bridge.own(viewModel)
        bridge.bind(viewModel.uiState) { [weak self] in self?.apply($0) }
        bridge.bind(viewModel.marked) { [weak self] marked in
            self?.wasMarked(isFinished: marked.isFinished) { viewModel.undoMark(token: marked.undo) }
        }
    }

    /// Marks the part as finished, or as not finished when it is. One tap: it can be taken back.
    func toggleMark() {
        guard let part else { return }
        markFinished(!part.isFinished)
    }

    func undoMark() {
        takeMarkBack?()
        takeMarkBack = nil
    }

    /// The mark is saved, and `undo` takes it back.
    func wasMarked(isFinished: Bool, undo: @escaping () -> Void) {
        takeMarkBack = undo
        if isFinished, let part { announce(String(localized: .partFinishedA11Y(part.name))) }
    }

    func apply(_ state: any PartSheetUiState) {
        switch state.sealedType() {
        case .loading: break
        case .gone: isGone = true
        case .ready(let type):
            isGone = false
            part = PartDetails(type.value)
        }
    }
}
