import SwiftUI
@preconcurrency import Shared

/// How fast the book is read. The system puts the focus on the first row, so that is a small step and not the slowest
/// speed there is.
struct SpeedMenu: View {
    let player: PlayerObserver

    var body: some View {
        Menu {
            Section {
                Button(String(localized: "tv.slower").titleStyled) { player.stepSpeed(.Slower) }
                Button(String(localized: "tv.faster").titleStyled) { player.stepSpeed(.Faster) }
            }
            Section {
                // A heading would be left out here: the system shows only one that a menu begins with.
                Text(String(localized: "player.sheet_this_book_only"))
                Picker(String(localized: "player.speed"), selection: speed) {
                    ForEach(PlaybackRates.options(including: player.playbackSpeed), id: \.self) { rate in
                        Text(Self.label(rate)).tag(rate)
                    }
                }
                .pickerStyle(.inline)
                .labelsHidden()
            }
        } label: {
            Label(Self.label(player.playbackSpeed), systemImage: "gauge.with.dots.needle.67percent")
        }
        .accessibilityLabel(String(localized: "player.speed"))
        .accessibilityValue(Self.label(player.playbackSpeed))
    }

    private var speed: Binding<Float> {
        Binding { player.playbackSpeed } set: { player.setSpeed($0) }
    }

    private static func label(_ rate: Float) -> String { PlaybackPresets.shared.speedLabel(speed: rate) }
}

/// The sleep timer: starting one, or while it runs, more time or none.
struct SleepMenu: View {
    let player: PlayerObserver
    let isFocused: Bool

    var body: some View {
        Menu {
            if let minutes = PlayerWords.sleepMinutes(player) {
                Section(String(localized: .tvSleepPausesIn(Int32(minutes)))) {
                    if player.snapshot.sleepTimerCanExtend {
                        ForEach(SleepTimerOption.extensionMinutes, id: \.self) { more in
                            Button(String(localized: .tvAddMinutes(Int32(more))).titleStyled) {
                                player.extendSleepTimer(minutes: more)
                            }
                        }
                    }
                    Button(String(localized: "player.sheet_turn_off_timer_ios")) { player.cancelSleepTimer() }
                }
            } else {
                Section(String(localized: "player.sheet_sleep_title_ios")) {
                    if player.snapshot.offersEndOfChapter {
                        Button(String(localized: .tvSleepEndOfChapter(Int32(minutesInChapter))).titleStyled) {
                            player.setSleepTimerEndOfChapter()
                        }
                    }
                    ForEach(SleepTimerOption.durationMinutes, id: \.self) { minutes in
                        Button(SleepTimerOption.formatDuration(minutes).titleStyled) {
                            player.setSleepTimer(minutes: minutes)
                        }
                    }
                }
            }
        } label: {
            if let minutes = PlayerWords.sleepMinutes(player) {
                Label {
                    Text(String(localized: .playerSheetCustomMinutes(Int32(minutes))))
                } icon: {
                    // Lit while it runs. The focus is white already, and orange on it is hard to see.
                    Image(systemName: "moon.fill").foregroundStyle(isFocused ? .black : Color(.brandCoral))
                }
            } else {
                Image(systemName: "moon.fill")
            }
        }
        .accessibilityLabel(String(localized: "player.sheet_sleep_title_ios"))
        .accessibilityValue(
            PlayerWords.sleepMinutes(player).map { String(localized: .tvSleepPausesIn(Int32($0))) }
                ?? String(localized: "player.sleep_off")
        )
    }

    private var minutesInChapter: Int {
        let left = Double(player.progress.chapterRemainingMs)
        return PlayerWords.minutes(Int64(left / Double(max(player.playbackSpeed, 0.1))), isEndOfChapter: true)
    }
}

struct MoreMenu: View {
    let player: TelevisionPlayer
    let addToShelf: () -> Void

    @Environment(LibraryPlaces.self) private var places

    var body: some View {
        Menu {
            if let bookId = player.observer.currentBookId {
                row(String(localized: "player.np_go_to_book_ios"), "book.closed.fill", to: .book(bookId))
            }
            if let seriesId = player.observer.seriesId {
                row(String(localized: "player.np_go_to_series_ios"), "square.stack.fill", to: .series(seriesId))
            }
            authors
            Button(String(localized: "book.detail_add_to_shelf_ios") + "…", systemImage: "plus", action: addToShelf)
        } label: {
            Image(systemName: "ellipsis")
        }
        .accessibilityLabel(String(localized: "tv.more"))
    }

    @ViewBuilder
    private var authors: some View {
        let authors = player.observer.authors
        if authors.count > 1 {
            Menu(String(localized: "player.go_to_author_multiple_ios"), systemImage: "person.fill") {
                ForEach(authors, id: \.id) { author in
                    Button(author.name) { go(to: .contributor(author.id, role: "author")) }
                }
            }
        } else if let author = authors.first {
            row(
                String(localized: "player.go_to_author_ios"), "person.fill", to: .contributor(author.id, role: "author")
            )
        }
    }

    private func row(_ title: String, _ symbol: String, to route: LibraryPlaces.Route) -> some View {
        Button(title, systemImage: symbol) { go(to: route) }
    }

    private func go(to route: LibraryPlaces.Route) {
        player.isOpen = false
        places.open(route)
    }
}
