import SwiftUI

/// Which chapters of a book are a part of it: whole stories of a collection, or chapters chosen by the first and the
/// last. Pushed inside the editor's sheet, over the order or over the list of books to add.
struct PartChooserView: View {
    let chooser: PartChooserObserver

    var body: some View {
        if let stories = chooser.stories {
            // The chapters over it go back to it, which loses nothing. Holding their Back would list the pages under it
            // too, and leave without asking, so with something to lose they have a plain one.
            PartStoriesPage(page: stories, chooser: chooser)
                .guardsUnsavedEdits(hasChanges: chooser.hasChanges)
                .navigationDestination(isPresented: Binding(
                    get: { chooser.showsChapters },
                    set: { if !$0, chooser.showsChapters { chooser.chooseStories() } }
                )) {
                    if let chapters = chooser.chapters {
                        PartChaptersPage(page: chapters, chooser: chooser)
                            .navigationBarBackButtonHidden(chooser.hasChanges)
                            .toolbar {
                                if chooser.hasChanges {
                                    ToolbarItem(placement: .cancellationAction) {
                                        Button(String(localized: "common.back"), systemImage: "chevron.backward") {
                                            chooser.chooseStories()
                                        }
                                    }
                                }
                            }
                    }
                }
        } else if let chapters = chooser.chapters {
            PartChaptersPage(page: chapters, chooser: chooser)
                .guardsUnsavedEdits(hasChanges: chooser.hasChanges)
        } else {
            LoadingStateView()
                .navigationTitle(String(localized: "part_chooser.chapters_title_ios"))
                .navigationBarTitleDisplayMode(.inline)
        }
    }
}

extension View {
    /// Pushes the chooser while it is open and `isHere` is the page under it.
    func partChooser(_ chooser: PartChooserObserver, isHere: Bool) -> some View {
        navigationDestination(
            isPresented: Binding(
                get: { isHere && chooser.isOpen },
                set: { if !$0 { chooser.close() } }
            )
        ) {
            PartChooserView(chooser: chooser)
        }
    }
}

/// The chapters: a tap chooses the end that is on, first the first chapter, then the last. The name comes once there is
/// a chapter to name it after.
struct PartChaptersPage: View {
    let page: PartChapters
    let chooser: PartChooserObserver

    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @AccessibilityFocusState private var focus: Int?
    @State private var isSearching = false

    /// At the accessibility sizes the two ends are as tall as a phone, so they and the name scroll with the list.
    private var endsScroll: Bool { typeSize.isAccessibilitySize }
    /// Once there is a chapter to name the part after, the name stays over the list.
    private var namePins: Bool { page.chosen != nil && !endsScroll }

    var body: some View {
        VStack(spacing: 0) {
            // Above the list, which opens at the part's own chapters. A search needs the room.
            if namePins, !isSearching { pinnedName }
            ScrollViewReader { proxy in
                list.onChange(of: chooser.reveal, initial: true) { _, reveal in
                    if let reveal { Task { await show(reveal, in: proxy) } }
                }
            }
            .safeAreaBar(edge: .bottom) {
                if !endsScroll {
                    PartEndsPanel(page: page, onChoose: choose)
                        .padding(.horizontal, Spacing.m)
                        .padding(.vertical, Spacing.xs)
                }
            }
        }
        // The list's own, so the name stands on the same page.
        .background(Color(.systemGroupedBackground))
        .animation(reduceMotion ? nil : .default, value: page.chosen == nil)
        .searchable(
            text: Binding(get: { chooser.query.text }, set: { chooser.search($0) }),
            isPresented: $isSearching,
            placement: .navigationBarDrawer(displayMode: .always),
            prompt: Text(String(localized: "part_chooser.search"))
        )
        .navigationTitle(String(localized: "part_chooser.chapters_title_ios"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                Button(PartChooserText.finish(page.task)) { chooser.finish() }
                    .disabled(!page.canFinish || page.isSaving)
            }
        }
    }

    private var pinnedName: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            if page.hasLostChapters { chaptersChanged }
            nameField(label: String(localized: "common.name"))
                .padding(.horizontal, Spacing.m)
                .padding(.vertical, Spacing.xs)
                .background(Color.luSurface2, in: .rect(cornerRadius: Radius.m))
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, Spacing.m)
        .padding(.vertical, Spacing.xs)
    }

    private var list: some View {
        List {
            // Opened on the chapters of a book with stories: there is no page under this one that has them.
            if page.hasStories, chooser.stories == nil {
                Section {
                    Button(String(localized: "part_chooser.parts_title_ios")) { chooser.chooseStories() }
                }
            }
            if page.hasLostChapters, !namePins {
                Section { chaptersChanged }
            }
            if endsScroll {
                if page.chosen != nil {
                    Section(String(localized: "common.name")) { nameField() }
                }
                Section { PartEndsPanel(page: page, onChoose: choose) }
            }
            Section {
                if page.chapters.isEmpty {
                    Text(String(localized: "part_chooser.search_no_matches")).foregroundStyle(.secondary)
                }
                ForEach(page.chapters) { chapter in
                    ChapterToChooseRow(
                        chapter: chapter, ends: page.ends(at: chapter), marker: page.marker, total: chooser.chapterTotal
                    ) {
                        isSearching = false
                        chooser.pick(chapter)
                    }
                    .id(chapter.id)
                    .accessibilityFocused($focus, equals: chapter.id)
                }
            }
        }
        .listStyle(.insetGrouped)
        .scrollDismissesKeyboard(.interactively)
    }

    /// A rescan took chapters of the part, so it needs others.
    private var chaptersChanged: some View {
        Label(String(localized: "series.order_chapters_changed"), systemImage: "exclamationmark.triangle")
    }

    private func nameField(label: String? = nil) -> some View {
        AppTextField(
            placeholder: String(localized: "common.name"),
            text: Binding(get: { chooser.name.text }, set: { chooser.typeName($0) }),
            entry: .words,
            label: label,
            error: page.isNameTooLong ? PartChooserText.nameTooLong : nil,
            clearable: true,
            submitLabel: .done
        )
        .disabled(page.isSaving)
    }

    private func choose(_ end: PartChooserEnd) {
        if page.chapter(at: end) != nil { isSearching = false }
        chooser.choose(end)
    }

    /// Brings a chapter into view, and VoiceOver to it. A row out of sight isn't there to focus until the list has
    /// scrolled to it.
    private func show(_ reveal: ChapterReveal, in proxy: ScrollViewProxy) async {
        // As the page opens, where the name scrolls with the chapters, the list stays at the name.
        guard reveal.takesFocus || !endsScroll else { return }
        withAnimation(reduceMotion ? nil : .default) { proxy.scrollTo(reveal.chapterId, anchor: .center) }
        guard reveal.takesFocus else { return }
        try? await Task.sleep(for: .milliseconds(50))
        focus = reveal.chapterId
    }
}

/// One chapter: its title, its number and length, and which end of the part it is.
private struct ChapterToChooseRow: View {
    let chapter: ChapterToChoose
    let ends: [PartChooserEnd]
    /// The end a tap makes it.
    let marker: PartChooserEnd
    let total: Int
    let onPick: () -> Void

    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: Spacing.xs))
            : AnyLayout(HStackLayout(spacing: Spacing.s))
        Button(action: onPick) {
            layout {
                VStack(alignment: .leading, spacing: 2) {
                    Text(chapter.title).foregroundStyle(Color.primary)
                    Text(PartChooserText.detail(chapter))
                        .font(.footnote)
                        .foregroundStyle(Color.secondary)
                }
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, alignment: .leading)
                HStack(spacing: Spacing.xxs) {
                    ForEach(ends, id: \.self) { end in
                        Text(PartChooserText.mark(end))
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(Color.luOnTint)
                            .padding(.horizontal, Spacing.xs)
                            .padding(.vertical, 2)
                            .background(Color.luTint, in: .capsule)
                    }
                }
            }
            .contentShape(Rectangle())
        }
        .listRowBackground(Color.luSurface2.overlay(chapter.isInPart ? Color.luTint.opacity(0.12) : Color.clear))
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(PartChooserText.spoken(chapter, total: total))
        .accessibilityValue(ends.map(PartChooserText.mark).joined(separator: ", "))
        .accessibilityHint(PartChooserText.hint(marker))
        .accessibilityAddTraits(chapter.isInPart ? [.isButton, .isSelected] : .isButton)
        .accessibilityAction { onPick() }
    }
}

/// The two ends of the part, the one being chosen outlined, and what they make: how many chapters, how long, and which
/// other parts have some of them.
private struct PartEndsPanel: View {
    let page: PartChapters
    let onChoose: (PartChooserEnd) -> Void

    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(spacing: Spacing.xs))
            : AnyLayout(HStackLayout(spacing: Spacing.xs))
        VStack(alignment: .leading, spacing: Spacing.xs) {
            layout {
                end(.first)
                end(.last)
            }
            // Two boxes side by side are as tall as the taller.
            .fixedSize(horizontal: false, vertical: true)
            Text(PartChooserText.summary(page)).font(.subheadline)
            if let overlap = PartChooserText.overlap(page.overlaps) {
                Text(overlap)
                    .font(.footnote)
                    .foregroundStyle(Color.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func end(_ end: PartChooserEnd) -> some View {
        let isOn = page.marker == end
        return Button { onChoose(end) } label: {
            VStack(alignment: .leading, spacing: 2) {
                Text(PartChooserText.title(of: end))
                    .font(.caption)
                    .foregroundStyle(Color.secondary)
                Text(PartChooserText.value(of: end, in: page))
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(isOn ? Color.luTintInk : Color.primary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, minHeight: TapTarget.minimum, maxHeight: .infinity, alignment: .topLeading)
            .padding(.horizontal, Spacing.s)
            .padding(.vertical, Spacing.xs)
            .background(Color.luSurface2, in: .rect(cornerRadius: Radius.m))
            .overlay {
                RoundedRectangle(cornerRadius: Radius.m)
                    .strokeBorder(isOn ? Color.luTint : Color.luSeparator, lineWidth: isOn ? 2 : 1)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(PartChooserText.title(of: end))
        .accessibilityValue(PartChooserText.value(of: end, in: page))
        .accessibilityAddTraits(isOn ? [.isButton, .isSelected] : .isButton)
        .accessibilityAction { onChoose(end) }
    }
}
