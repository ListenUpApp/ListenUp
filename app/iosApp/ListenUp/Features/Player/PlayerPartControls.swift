import SwiftUI

/// The transport, or what takes its place: a state card, or the end of a part.
struct PlayerMainControls: View {
    let observer: PlayerObserver

    var body: some View {
        switch observer.slot {
        case .card(let card):
            PlayerStateCardView(
                card: card,
                onAction: { observer.onCardAction($0) },
                onRate: { observer.rate(halfStars: $0) }
            )
            .asksBeforeLosingPlace(observer.storyStarter, isHere: true)
            .onDisappear { observer.storyStarter.dismissQuestion() }
        case .partEnded(let ended):
            PartEndedCard(ended: ended, bookTitle: observer.bookTitle) { observer.parts.perform($0) }
                .asksBeforeLosingPlace(observer.parts.storyStarter, isHere: true)
                .onDisappear { observer.parts.storyStarter.dismissQuestion() }
        case .transport, .waiting:
            PlayerTransportControls(observer: observer).disabled(observer.slot == .waiting)
        }
    }
}

/// "Back to Low Water": the way back to a part that was left for another chapter, for as long as there is one.
struct PartReturnButton: View {
    let observer: PlayerObserver

    var body: some View {
        if let left = observer.part.left {
            Button { observer.parts.returnToPart() } label: {
                Label(String(localized: .partBackTo(left.name)), systemImage: "arrow.uturn.backward")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Color.luTintInk)
                    // Wraps rather than truncates at large text sizes (HIG, Typography).
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(minHeight: TapTarget.minimum)
            }
            .buttonStyle(.bordered)
            .buttonBorderShape(.capsule)
            .tint(.luTint)
            .accessibilityLabel(Self.spokenLabel(left))
            .frame(maxWidth: .infinity)
            .padding(.top, Spacing.s)
        }
    }

    /// "Back to Low Water, chapter 7."
    static func spokenLabel(_ left: PartLeftValue) -> String {
        guard let number = left.chapterNumber else { return String(localized: .partBackToA11Y(left.name)) }
        return String(format: String(localized: "part.back_to_chapter_a11y"), left.name, Int32(number))
    }
}

/// Under a chapter list's summary while a part plays: what shows the rest of the book, and what choosing from it does.
struct PartChaptersToggle: View {
    let list: PlayerChapterList
    @Binding var showsAll: Bool

    var body: some View {
        if let title = list.toggleTitle {
            VStack(alignment: .leading, spacing: 0) {
                if let note = list.leavingNote {
                    Text(note)
                        .font(.footnote)
                        .foregroundStyle(Color.luQuietInk)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.top, Spacing.xxs)
                }
                Button { showsAll.toggle() } label: {
                    Text(title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Color.luTintInk)
                        .multilineTextAlignment(.leading)
                        .frame(minHeight: TapTarget.minimum)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
    }
}

/// The end of a part: when it was heard, what the reading order goes on with, and the way on into the book. Nothing
/// starts by itself, and there are no stars, as the book isn't finished by it.
struct PartEndedCard: View {
    let ended: PartEndedValue
    let bookTitle: String
    let onAction: (PartEndedAction) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            Text(Self.finishedLine(ended, now: .now))
                .font(.footnote.weight(.semibold))
                .foregroundStyle(.secondary)
            ForEach(ended.notes(bookTitle: bookTitle), id: \.self) { note in
                // A long title wraps rather than being cut.
                Text(note).font(.subheadline).fixedSize(horizontal: false, vertical: true)
            }
            if let next = ended.next { AfterPartRow(next: next) }
            ViewThatFits(in: .horizontal) {
                HStack(spacing: Spacing.s) { buttons }
                VStack(spacing: Spacing.s) { buttons }
            }
            .padding(.top, Spacing.xxs)
        }
        .playerCardSurface()
        // It replaces the controls under VoiceOver's cursor.
        .onAppear { VoiceOverAnnouncement.post(String(localized: .partFinishedA11Y(ended.part.name))) }
    }

    @ViewBuilder
    private var buttons: some View {
        // By place, so that taking a mark back is the same button.
        ForEach(Array(ended.actions.enumerated()), id: \.offset) { place, action in
            let button = Button { onAction(action) } label: {
                Text(Self.title(of: action, part: ended.part.name, book: bookTitle)).frame(maxWidth: .infinity)
            }
            if place == 0, action != .undoBookFinished {
                button.prominentAction().buttonBorderShape(.capsule)
            } else {
                button.buttonStyle(.bordered).controlSize(.large).buttonBorderShape(.capsule)
            }
        }
    }

    /// "Finished Today · 6 hr, 17 min · Dec 8 – Dec 14", or the length alone when it isn't known when.
    static func finishedLine(_ ended: PartEndedValue, now: Date) -> String {
        guard let listened = ended.listened else { return DurationFormatting.abbreviated(ms: ended.part.lengthMs) }
        return FinishedCardText.eyebrow(finishedAt: listened.finishedAt, now: now) + " · "
            + FinishedCardText.meta(
                durationMs: ended.part.lengthMs, startedAt: listened.startedAt, finishedAt: listened.finishedAt
            )
    }

    /// "Keep Playing Low Water and Other Stories". For a part named like its book it is "Keep Playing the Book", which
    /// can't be read as playing the part again.
    static func title(of action: PartEndedAction, part: String, book: String) -> String {
        guard action == .keepPlaying, part != book else { return action.title }
        return String(localized: .partKeepPlayingNamedIos(book))
    }
}

/// "Next in Ultimate Read Order", the book or part, and "18 of 28".
struct AfterPartRow: View {
    let next: AfterPart

    var body: some View {
        HStack(spacing: Spacing.s) {
            BookCoverImage(bookId: next.book.id, coverPath: next.book.coverPath, coverHash: next.book.coverHash)
                .frame(width: 56, height: 56)
                .clipShape(RoundedRectangle(cornerRadius: Radius.s, style: .continuous))
            VStack(alignment: .leading, spacing: 0) {
                Text(String(localized: .homeNextInOrderIos(next.orderName))).font(.caption).foregroundStyle(.secondary)
                Text(next.name).font(.body.weight(.semibold)).lineLimit(2)
                Text(Self.place(next)).font(.footnote).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Self.spokenLabel(next))
    }

    /// "18 of 28", and for a part the book that it is from.
    static func place(_ next: AfterPart) -> String {
        let place = String(format: String(localized: "series.x_of_y"), Int32(next.number), Int32(next.total))
        return [next.partName.map { PartLine.from(part: $0, book: next.book.title) }, place]
            .compactMap(\.self).joined(separator: " · ")
    }

    static func spokenLabel(_ next: AfterPart) -> String {
        String(
            format: String(localized: "part.next_a11y"), next.orderName, next.name, Int32(next.number),
            Int32(next.total)
        )
    }
}
