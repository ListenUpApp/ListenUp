import SwiftUI

/// A part of a book, opened from its place in a reading order: what it is, how far the listener is, and the ways to
/// play and mark it. A part has no page of its own.
struct PartSheet: View {
    let entryId: String
    let starter: PartStarterObserver

    var body: some View {
        WithObserver(id: entryId) { deps in
            PartSheetObserver(viewModel: deps.createPartSheetViewModel(entryId: entryId))
        } content: { observer in
            PartSheetContent(entryId: entryId, observer: observer, starter: starter)
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

struct PartSheetContent: View {
    let entryId: String
    let observer: PartSheetObserver
    let starter: PartStarterObserver

    @Environment(\.dismiss) private var dismiss
    @Environment(\.openActivitySubject) private var openSubject
    @State private var isAskingToStartOver = false

    var body: some View {
        NavigationStack {
            Group {
                if let part = observer.part {
                    details(part)
                } else {
                    LoadingStateView()
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Color.luSurface)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button(role: .close) { dismiss() }
                }
            }
        }
        .asksBeforeLosingPlace(starter, isHere: true)
        .onChange(of: observer.isGone) { _, isGone in if isGone { dismiss() } }
        // It plays now, so the sheet has done its job.
        .onChange(of: starter.startCount) { _, _ in dismiss() }
    }

    private func details(_ part: PartDetails) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.l) {
                heading(part)
                VStack(spacing: Spacing.s) {
                    playButtons(part)
                    quietButton(String(localized: .discoverActivityOpen(part.bookTitle))) {
                        dismiss()
                        openSubject(.book(part.bookId))
                    }
                    if part.offersMark { mark(part) }
                }
            }
            .padding(.horizontal, Spacing.l)
            .padding(.bottom, Spacing.l)
        }
        .scrollBounceBehavior(.basedOnSize)
        .alert(String(localized: "book.detail_restart_title"), isPresented: $isAskingToStartOver) {
            Button(String(localized: "common.cancel"), role: .cancel) {}
            Button(String(localized: "part.start_over_ios")) { starter.startOver(entryId) }
        }
    }

    private func heading(_ part: PartDetails) -> some View {
        VStack(alignment: .leading, spacing: Spacing.xxs) {
            Text(part.name)
                .font(.title2.bold())
                .accessibilityAddTraits(.isHeader)
            Text(SeriesOrderText.rowDetail(part.place, status: nil))
                .foregroundStyle(.secondary)
                .accessibilityLabel(part.spokenPlace ?? part.place)
            Text(part.status)
                .font(.subheadline)
                .foregroundStyle(.secondary)
            if let fraction = part.fraction {
                ProgressBar(progress: fraction)
                    .frame(height: 4)
                    .padding(.top, Spacing.xxs)
                    .accessibilityHidden(true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private func playButtons(_ part: PartDetails) -> some View {
        Button { starter.play(entryId, of: part.bookTitle) } label: {
            ActionLabel(title: PartText.play(part.offer), systemImage: "play.fill")
        }
        .prominentAction()
        .buttonBorderShape(.capsule)
        if part.offer == .continueOrStartOver {
            Button { isAskingToStartOver = true } label: {
                ActionLabel(title: String(localized: "part.start_over_ios"))
            }
            .buttonStyle(.bordered)
            .controlSize(.large)
            .buttonBorderShape(.capsule)
            .tint(Color.luTintInk)
        }
    }

    /// "Mark as Finished", and Undo beside its result until the sheet closes.
    @ViewBuilder
    private func mark(_ part: PartDetails) -> some View {
        let title = PartText.mark(isFinished: part.isFinished)
        ExplainedOption(.label(title), part.marking) { explain in
            if let explain {
                UnavailableButton(title: title, availability: part.marking, explain: explain)
            } else {
                quietButton(title) { observer.toggleMark() }
            }
        }
        if observer.canUndoMark {
            quietButton(String(localized: "part.undo")) { observer.undoMark() }
        }
    }

    private func quietButton(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity, minHeight: TapTarget.minimum)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .foregroundStyle(Color.luTintInk)
    }
}

extension View {
    /// "Play Low Water?", before playing it loses the listener's place in the book. An alert has to come from what is
    /// on screen, so only the view that `isHere` asks.
    func asksBeforeLosingPlace(_ starter: PartStarterObserver, isHere: Bool) -> some View {
        alert(
            starter.question.map(PartText.title) ?? "",
            isPresented: Binding(
                get: { isHere && starter.question != nil },
                set: { if !$0, isHere { starter.dismissQuestion() } }
            ),
            presenting: starter.question
        ) { question in
            Button(String(localized: "common.cancel"), role: .cancel) {}
            Button(String(localized: "common.play")) { starter.playAnyway(question) }
                .keyboardShortcut(.defaultAction)
        } message: { question in
            Text(PartText.message(question))
        }
    }
}
