import SwiftUI

/// The chapter panel beside the player on iPad: "Chapters" over "68
/// chapters · 1 hr, 8 min", then every chapter. It replaces the Chapters button and its sheet wherever it shows (P22).
///
/// It opens centred on the chapter you're in, after it has laid out and without animating. When the chapter
/// changes it follows only if the old current row was fully in view; once you've scrolled away it holds still and
/// offers "Back to Current Chapter". The decision is the shared `ChapterListFollow`, through
/// `ChapterPanelFollow`, so iPad, Android and the web cannot disagree.
///
/// A card on the wash (HIG, Materials: "Don't use Liquid Glass in the content layer"): the board's translucent fill,
/// opaque under Increase Contrast (the Color Set) and under Reduce Transparency (HIG, Accessibility). Its width is
/// `PlayerLayoutMode.panelWidth`, set by the player.
struct NowPlayingChapterPanel: View {
    let observer: PlayerObserver

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.chapterPanelShowsOpaqueCard) private var showsOpaqueCard
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.colorSchemeContrast) private var colorSchemeContrast

    /// Which rows are fully in view, and the shared rule's answer when the chapter changes.
    @State private var follow = ChapterPanelFollow()
    /// The row the list rests on, centred: the current chapter's from the first layout.
    @State private var centredRowId: String?
    /// The whole book's chapters, while a part of it plays.
    @State private var showsAll = false

    static let cornerRadius: CGFloat = 26

    init(observer: PlayerObserver) {
        self.observer = observer
        _centredRowId = State(initialValue: Self.currentRowId(in: observer))
    }

    /// The card's fill: the board's translucent `luPlayerPanel`, or an opaque surface under Reduce Transparency.
    static func cardFill(reduceTransparency: Bool) -> Color {
        reduceTransparency ? Color(.secondarySystemBackground) : .luPlayerPanel
    }

    private static func currentRowId(in observer: PlayerObserver) -> String? {
        observer.chapterRows.first { $0.index == observer.chapterIndex }?.id
    }

    var body: some View {
        let card = RoundedRectangle(cornerRadius: Self.cornerRadius, style: .continuous)
        let list = observer.chapterList(showsAll: showsAll)
        VStack(alignment: .leading, spacing: 0) {
            header(list)
            chapterList(list)
        }
        // Each part opens on its own chapters.
        .onChange(of: observer.part.part) { showsAll = false }
        .padding(.top, Spacing.m)
        .padding(.horizontal, Spacing.xs)
        .padding(.bottom, Spacing.xs)
        .frame(maxHeight: .infinity, alignment: .top)
        .background(Self.cardFill(reduceTransparency: reduceTransparency || showsOpaqueCard), in: card)
        .overlay(card.strokeBorder(border, lineWidth: 0.5))
        .shadow(color: .black.opacity(0.08), radius: 12, x: 0, y: 6)
    }

    /// The board's white hairline in light; the system separator otherwise, which has its own Increase Contrast variant.
    private var border: Color {
        colorScheme == .light && colorSchemeContrast == .standard ? .white.opacity(0.9) : .luSeparator
    }

    private func header(_ list: PlayerChapterList) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(String(localized: "player.chapters"))
                .font(.title3.bold())
                .foregroundStyle(.primary)
                .accessibilityAddTraits(.isHeader)
            Text(list.summary)
                .font(.footnote)
                .foregroundStyle(Color.luQuietInk)
            PartChaptersToggle(list: list, showsAll: $showsAll)
        }
        // Level with the rows' text: the card's inset plus the row's own.
        .padding(.horizontal, Spacing.m)
        .padding(.bottom, Spacing.xs)
    }

    private func chapterList(_ list: PlayerChapterList) -> some View {
        ScrollViewReader { proxy in
            VStack(spacing: Spacing.xs) {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 2) {
                        ForEach(list.rows) { chapter in
                            let isCurrent = observer.isCurrent(chapter)
                            PlayerChapterItem(
                                chapter: chapter,
                                note: list.notes[chapter.id],
                                leaves: list.leaves[chapter.id],
                                isCurrent: isCurrent,
                                isPlaying: observer.isPlaying,
                                // Closures, read in the current row's leaves: a progress tick never redraws the list.
                                remainingMs: isCurrent ? { observer.progress.chapterRemainingMs } : nil,
                                chapterFraction: isCurrent ? { observer.progress.chapterFraction } : nil,
                                tint: .luTint,
                                onTap: { observer.selectChapter(index: chapter.index) }
                            )
                            .id(chapter.id)
                            // Measured, because `onScrollVisibilityChange` can leave out a row that is in view from
                            // the start.
                            .onGeometryChange(for: Bool.self) { $0.isWhollyInScrollView } action: {
                                follow.setFullyVisible(chapter.index, $0)
                            }
                            // A long jump drops rows from the lazy stack without a visibility change.
                            .onDisappear { follow.setFullyVisible(chapter.index, false) }
                        }
                    }
                    .scrollTargetLayout()
                    .onGeometryChange(for: Bool.self) { $0.fitsScrollView } action: { follow.everyRowFits = $0 }
                }
                // The first layout already rests on the current row (centring before the container has laid out
                // is what left the web's list at chapter 1).
                .scrollPosition(id: $centredRowId, anchor: .center)
                // Reduce Motion can change while the panel is open; every move after that obeys it.
                .onChange(of: reduceMotion, initial: true) { _, on in follow.reduceMotion = on }
                .task(id: observer.chapterIndex) {
                    // After the layout, so the jump lands; then by the shared rule on every chapter change.
                    follow.reduceMotion = reduceMotion
                    await Task.yield()
                    perform(follow.onCurrent(observer.chapterIndex), proxy)
                }
                .onChange(of: showsAll) {
                    Task {
                        await Task.yield()
                        perform(.centre(animated: false), proxy)
                    }
                }

                if follow.showsBackToCurrent {
                    backToCurrent(proxy)
                }
            }
        }
    }

    /// "Back to Current Chapter", at the foot of the list while the current row is out of view. A bordered
    /// coral button (HIG, Buttons), its words in the deeper coral ink so they read at 4.5:1 on the tint.
    private func backToCurrent(_ proxy: ScrollViewProxy) -> some View {
        Button {
            perform(follow.backToCurrent(), proxy)
        } label: {
            Text(String(localized: "player.np_back_to_current_ios"))
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Color.luTintInk)
                // Wraps rather than truncates at large text sizes (HIG, Typography).
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, minHeight: TapTarget.minimum)
        }
        .buttonStyle(.bordered)
        .controlSize(.large)
        .tint(.luTint)
    }

    private func perform(_ move: ChapterPanelFollow.Move, _ proxy: ScrollViewProxy) {
        guard case .centre(let animated) = move, let target = Self.currentRowId(in: observer) else { return }
        if animated {
            withAnimation(.smooth) { proxy.scrollTo(target, anchor: .center) }
        } else {
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) { proxy.scrollTo(target, anchor: .center) }
        }
    }
}

private nonisolated extension GeometryProxy {
    /// Whether the scroll view around this view shows all of its height, give or take a rounded half point.
    var isWhollyInScrollView: Bool {
        guard let shown = bounds(of: .scrollView) else { return false }
        return shown.minY <= 0.5 && size.height <= shown.maxY + 0.5
    }

    /// Whether this view, the whole content of a scroll view, is no taller than it.
    var fitsScrollView: Bool {
        guard let shown = bounds(of: .scrollView) else { return false }
        return size.height <= shown.height + 0.5
    }
}

extension EnvironmentValues {
    /// Draws the chapter panel's Reduce Transparency card whatever the system setting, which SwiftUI cannot override:
    /// for Xcode previews and the review snapshots. The system setting still applies everywhere else.
    @Entry var chapterPanelShowsOpaqueCard = false
}
