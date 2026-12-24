import SwiftUI

/// An opened sitting over the list: the book's title, a close button, and medium and large detents.
struct SittingSheet: View {
    let detail: SittingDetail
    let clock: HistoryClock
    let observer: ListeningHistoryObserver

    var body: some View {
        NavigationStack {
            SittingDetailView(detail: detail, clock: clock, observer: observer)
                .navigationTitle(HistoryText.title(detail.sitting.book))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button(role: .close) { observer.close() }
                    }
                }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

/// The same sitting beside the list. VoiceOver moves to its title when one opens.
struct SittingPane: View {
    let detail: SittingDetail
    let clock: HistoryClock
    let observer: ListeningHistoryObserver

    @AccessibilityFocusState private var isTitleFocused: Bool

    var body: some View {
        VStack(spacing: 0) {
            HStack(alignment: .firstTextBaseline, spacing: Spacing.s) {
                Text(HistoryText.title(detail.sitting.book))
                    .font(.title3.bold())
                    .accessibilityAddTraits(.isHeader)
                    .accessibilityFocused($isTitleFocused)
                Spacer(minLength: 0)
                Button { observer.close() } label: {
                    Image(systemName: "xmark")
                        .font(.body.weight(.semibold))
                        .frame(width: TapTarget.minimum, height: TapTarget.minimum)
                        .contentShape(Rectangle())
                }
                .foregroundStyle(.secondary)
                .buttonStyle(.plain)
                .accessibilityLabel(String(localized: "common.close"))
            }
            .padding(.leading, Spacing.l)
            .padding(.trailing, Spacing.xs)
            .padding(.top, Spacing.xs)
            SittingDetailView(detail: detail, clock: clock, observer: observer)
        }
        .overlay(alignment: .leading) { Divider().ignoresSafeArea() }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(String(localized: "history.detail_a11y"))
        .onChange(of: detail.sitting.id, initial: true) { _, _ in isTitleFocused = true }
    }
}

/// What a sitting was, the places in it to go back to, and the ways to play from it.
struct SittingDetailView: View {
    let detail: SittingDetail
    let clock: HistoryClock
    let observer: ListeningHistoryObserver

    @Environment(\.openListeningHistory) private var openListeningHistory

    private var sitting: Sitting { detail.sitting }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.l) {
                SittingHeader(sitting: sitting, clock: clock)
                SittingTimeline(
                    moments: detail.moments,
                    clock: clock,
                    onPlay: sitting.book.canPlay ? { observer.play(from: $0) } : nil
                )
                actions
            }
            .padding(.horizontal, Spacing.l)
            .padding(.vertical, Spacing.m)
        }
        .scrollBounceBehavior(.basedOnSize)
        .background(Color.luSurface)
        // On the detail, not the list: an alert must be asked from the sheet that is on screen.
        .alert(
            observer.question?.title ?? "",
            isPresented: Binding(
                get: { observer.question != nil },
                set: { if !$0 { observer.dismissQuestion() } }
            ),
            presenting: observer.question
        ) { question in
            Button(String(localized: "common.cancel"), role: .cancel) {}
            Button(String(localized: "history.go_back_ios")) { observer.goBack(question) }
                .keyboardShortcut(.defaultAction)
        } message: { question in
            Text(question.message)
        }
    }

    private var actions: some View {
        VStack(spacing: Spacing.s) {
            if sitting.book.canPlay {
                Button { observer.play(from: sitting.to) } label: {
                    ActionLabel(title: String(localized: "history.play_from_stopped_ios"), systemImage: "play.fill")
                }
                .prominentAction()
                .buttonBorderShape(.capsule)
                Button { observer.play(from: sitting.from) } label: {
                    ActionLabel(title: String(localized: "history.play_from_started_ios"))
                }
                .buttonStyle(.bordered)
                .controlSize(.large)
                .buttonBorderShape(.capsule)
                .tint(Color.luTintInk)
            } else if sitting.book.library != nil {
                Text(String(localized: "history.book_held"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            if observer.bookId == nil {
                Button(action: openAllForBook) {
                    Text(String(localized: "history.all_for_book_ios"))
                        .frame(maxWidth: .infinity, minHeight: TapTarget.minimum)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .foregroundStyle(Color.luTintInk)
            }
        }
    }

    /// The book's own history goes on the page's stack, so the sheet gets out of its way.
    private func openAllForBook() {
        observer.close()
        openListeningHistory(ListeningHistoryDestination(bookId: sitting.book.bookId))
    }
}

/// The cover, the author, when it was, and "47m listened · 1.5× · on iPad".
private struct SittingHeader: View {
    let sitting: Sitting
    let clock: HistoryClock

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        let arrangement = dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: Spacing.s))
            : AnyLayout(HStackLayout(alignment: .center, spacing: Spacing.m))
        arrangement {
            HistoryCover(book: sitting.book, size: 72)
            VStack(alignment: .leading, spacing: 2) {
                if let author = sitting.book.library?.author {
                    Text(author).foregroundStyle(.secondary)
                }
                Text(when)
                Text(HistoryText.summary(sitting)).foregroundStyle(.secondary)
            }
            .font(.subheadline)
            .monospacedDigit()
            .accessibilityElement(children: .combine)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// "Tuesday · 9:41–10:38 PM".
    private var when: String {
        [
            clock.shortDay(clock.date(ofMs: sitting.startedAtMs)),
            clock.range(sitting.startedAtMs, sitting.endedAtMs)
        ].joined(separator: HistoryText.separator)
    }
}
