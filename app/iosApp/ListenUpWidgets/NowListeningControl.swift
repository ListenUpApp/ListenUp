import AppIntents
import ListenUpActivityKit
import SwiftUI
import WidgetKit

/// The Control Center, Lock Screen and Action button control: the book's title, whether it plays, and a tap that plays
/// or pauses it in place. With no book in progress it says "Start a book" and opens the Library.
///
/// Every state is one toggle, because a control's template cannot switch between a toggle and a button. On a locked
/// phone iOS hides the title and shows the control's name instead.
struct NowListeningControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: WidgetKinds.nowListeningControl, provider: Provider()) { state in
            ControlWidgetToggle(
                state.title,
                isOn: state.isPlaying,
                action: SetListeningIntent(bookId: state.bookId)
            ) { isPlaying in
                Label(state.status(isPlaying: isPlaying), systemImage: state.symbol(isPlaying: isPlaying))
            }
            .tint(Color("BrandCoral"))
            .privacySensitive()
        }
        .displayName("Now listening")
        .description("Play or pause the book you are listening to.")
    }

    struct Provider: ControlValueProvider {
        var previewValue: NowListeningControlState { NowListeningControlState(WidgetSamples.content) }

        func currentValue() async throws -> NowListeningControlState {
            // Read as a widget would now, so a "playing" the app never took back is not repeated here.
            let moment = WidgetMoment.timeline(for: WidgetSnapshotStore.shared?.read(), at: Date()).first
            return NowListeningControlState(moment?.content)
        }
    }
}

/// What the control says and does.
struct NowListeningControlState: Sendable {
    let title: String
    let bookId: String?
    let isPlaying: Bool
    private let idleStatus: String

    init(_ content: WidgetContent?) {
        switch content {
        case .listening(let listening):
            title = listening.book.title
            bookId = listening.book.id
            isPlaying = listening.isPlaying
            idleStatus = "Paused"
        case .signedOut:
            title = "Sign in to ListenUp"
            bookId = nil
            isPlaying = false
            idleStatus = "Opens the app"
        case .nothingPlayed, nil:
            title = "Start a book"
            bookId = nil
            isPlaying = false
            idleStatus = "Pick from your library"
        }
    }

    func status(isPlaying: Bool) -> String { isPlaying && bookId != nil ? "Playing" : idleStatus }

    func symbol(isPlaying: Bool) -> String {
        guard bookId != nil else { return "book.closed.fill" }
        return isPlaying ? "pause.fill" : "play.fill"
    }
}
