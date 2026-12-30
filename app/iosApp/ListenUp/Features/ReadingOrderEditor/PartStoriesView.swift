import SwiftUI

/// The stories of a collection, to take whole ones as parts: all of them at first, which splits the book. Choosing the
/// chapters by hand is the first row, one tap on.
struct PartStoriesPage: View {
    let page: PartStories
    let chooser: PartChooserObserver

    var body: some View {
        List {
            Section {
                Button { chooser.chooseChapters() } label: {
                    HStack(spacing: Spacing.s) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(String(localized: "part_chooser.yourself_ios")).foregroundStyle(Color.luTintInk)
                            Text(String(localized: "part_chooser.yourself_detail"))
                                .font(.footnote)
                                .foregroundStyle(Color.secondary)
                        }
                        .multilineTextAlignment(.leading)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        Image(systemName: "chevron.forward")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(Color.luLabel3)
                            .accessibilityHidden(true)
                    }
                    .contentShape(Rectangle())
                }
            }
            if let bookLeaves = page.bookLeaves {
                Section {
                    Toggle(isOn: Binding(get: { bookLeaves }, set: { chooser.takeBookOut($0) })) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(String(localized: "part_chooser.take_out_ios"))
                            Text(String(localized: "part_chooser.take_out_detail"))
                                .font(.footnote)
                                .foregroundStyle(Color.secondary)
                        }
                    }
                    .tint(Color.luTint)
                }
            }
            Section {
                ForEach(page.stories) { story in
                    StoryToChooseRow(story: story) { chooser.toggle(story) }
                }
            } header: {
                StoriesHeader(page: page) { chooser.toggleAll() }
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(String(localized: "part_chooser.parts_title_ios"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                Button(PartChooserText.finish(page.task, count: page.chosenCount)) { chooser.finish() }
                    .disabled(!page.canFinish || page.isSaving)
            }
        }
    }
}

/// "9 Stories in This Book", with Select None beside it, or under it where large text leaves no room.
private struct StoriesHeader: View {
    let page: PartStories
    let onToggleAll: () -> Void

    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0))
            : AnyLayout(HStackLayout(spacing: Spacing.s))
        layout {
            Text(PartChooserText.stories(page.stories.count))
                .accessibilityAddTraits(.isHeader)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button(action: onToggleAll) {
                Text(String(localized: page.areAllChosen ? "part_chooser.select_none_ios" : "library.select_all_ios"))
                    .foregroundStyle(Color.luTintInk)
                    .frame(minWidth: TapTarget.minimum, minHeight: TapTarget.minimum)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
        .font(.subheadline)
        .textCase(nil)
    }
}

/// One story, ticked when it is taken.
private struct StoryToChooseRow: View {
    let story: StoryToChoose
    let onToggle: () -> Void

    @ScaledMetric(relativeTo: .body) private var checkSize: CGFloat = 24

    var body: some View {
        Button(action: onToggle) {
            HStack(spacing: Spacing.s) {
                CircularCheckMark(isOn: story.isChosen, size: min(checkSize, 40))
                VStack(alignment: .leading, spacing: 0) {
                    Text(story.name).foregroundStyle(Color.primary)
                    Text(PartChooserText.detail(story))
                        .font(.footnote)
                        .foregroundStyle(Color.secondary)
                }
                .multilineTextAlignment(.leading)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(PartChooserText.spoken(story))
        .accessibilityAddTraits(story.isChosen ? [.isButton, .isSelected] : .isButton)
        .accessibilityAction { onToggle() }
    }
}
