import SwiftUI

/// One book in the Series-detail "Books in Series" list. Cover + completion badge,
/// eyebrow ("Book 3", or the year in Publication order), title, an in-progress bar or metadata line, and a play/pause
/// button. The whole row navigates to the book; the button toggles playback. A `List` row: the list
/// supplies its insets and separator.
struct SeriesBookRow: View {
    let book: BookRow
    let eyebrow: String?
    let progress: ListeningProgress?
    let isFinished: Bool
    let isPlaying: Bool
    let onPlayTapped: () -> Void

    @Environment(\.restrictedBooks) private var restrictedBooks

    var body: some View {
        HStack(spacing: 14) {
            SeriesBookCover(book: book, isFinished: isFinished)
            VStack(alignment: .leading, spacing: 2) {
                if let eyebrow {
                    Text(eyebrow)
                        .font(.caption2.weight(.bold))
                        .kerning(0.4)
                        .textCase(.uppercase)
                        .foregroundStyle(Color.luTint)
                }
                Text(book.title)
                    .font(.body)
                    .foregroundStyle(.primary)
                    .lineLimit(2)
                    // The lock is silent on the cover; its reason follows the title instead, so
                    // VoiceOver reads the book first (HIG, VoiceOver).
                    .accessibilityLabel(
                        RestrictedMarker.label(book.title, isRestricted: restrictedBooks?.isRestricted(book.id) == true)
                    )
                detail
            }
            Spacer(minLength: 8)
            playButton
        }
        .contentShape(Rectangle())
    }

    @ViewBuilder private var detail: some View {
        if let progress, !isFinished {
            HStack(spacing: 9) {
                ProgressBar(progress: progress.fraction)
                    .frame(maxWidth: 150)
                    .frame(height: 4)
                Text("\(progress.percent)%")
                    .fixedSize()
                    .font(.caption).monospacedDigit()
                    .foregroundStyle(.secondary)
            }
            .padding(.top, Spacing.xxs)
        } else {
            Text(metadataText)
                .font(.footnote)
                .foregroundStyle(.secondary)
                .padding(.top, 2)
        }
    }

    private var metadataText: String {
        let duration = DurationFormatting.hoursMinutes(ms: book.duration)
        return isFinished
            ? "\(String(localized: "series.book_finished")) · \(duration)"
            : duration
    }

    private var playButton: some View {
        Button(action: onPlayTapped) {
            Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                .font(.system(size: 16, weight: .semibold)) // decorative fixed size
                .foregroundStyle(isPlaying ? Color.luOnTint : Color.primary)
                .frame(width: 40, height: 40)
                .background(Circle().fill(isPlaying ? Color.luTint : Color.luFill))
                .minimumTapTarget(visualSize: 40)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(String(localized: isPlaying ? "player.pause" : "player.play"))
    }
}

/// A book's cover in the series page's rows, with the lock on a restricted book and a check on a finished one.
struct SeriesBookCover: View {
    let book: BookRow
    let isFinished: Bool

    var body: some View {
        BookCoverImage(book: book)
            .accessibilityHidden(true)
            .frame(width: 54, height: 54)
            .clipShape(RoundedRectangle(cornerRadius: Radius.m, style: .continuous))
            .restrictedMarker(bookId: book.id, compact: true)
            .accessibilityHidden(true)
            .overlay(alignment: .bottomTrailing) {
                if isFinished {
                    Image(systemName: "checkmark")
                        .font(.system(size: 11, weight: .bold)) // decorative fixed size
                        .foregroundStyle(Color.luOnTint)
                        .frame(width: 22, height: 22)
                        .background(Circle().fill(Color.luTint))
                        .overlay(Circle().stroke(Color.luSurface2, lineWidth: 2))
                        .offset(x: 4, y: 4)
                }
            }
    }
}
