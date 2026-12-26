import SwiftUI

/// What the order menu does. An action the reader may not take is nil, and its item absent.
struct SeriesOrderActions {
    let choose: (SeriesOrderPick) -> Void
    let showAll: () -> Void
    /// Ask for a new order's name.
    var makeNew: (() -> Void)?
    /// Whether the connected server is up to new orders. While it isn't, the item is grayed over the reason.
    var makingAvailability = OptionAvailability.available
    /// Say more about that reason.
    var explainMaking: () -> Void = {}
    /// Open the editor of the order with this id.
    var edit: (String) -> Void = { _ in }
}

/// The order the page's books are listed in, as a pop-up button: its label is the order showing, its menu every order
/// on offer with a checkmark on the one you follow (HIG, Pop-up buttons: "a flat list of mutually exclusive options").
/// Past a handful of user-made orders it goes on to "All Reading Orders…", which opens them all in a searchable list.
/// Last come New and Edit, for a reader who may.
struct SeriesOrderMenu: View {
    let order: SeriesOrderPage
    /// Takes the whole width with its name wrapping in full, for when it can't share the heading's line.
    var fillsWidth = false
    let actions: SeriesOrderActions

    var body: some View {
        Menu {
            ForEach(order.menuGroups) { group in
                Section(group.title) {
                    ForEach(group.options) { option in
                        // A toggle, not a `Picker` per section: one selection spans every section, and a picker whose
                        // selection sits in another section has no valid tag. It draws and speaks the same checkmark.
                        Toggle(isOn: isFollowed(option)) {
                            Text(option.name)
                            if let detail = option.detail { Text(detail) }
                        }
                    }
                }
            }
            if order.hasMoreThanMenu {
                Button(String(localized: "series.order_all_ios"), action: actions.showAll)
            }
            Section {
                if let makeNew = actions.makeNew {
                    Button(
                        SeriesOrderText.makeNew(for: order.newOrderSeriesName), systemImage: "plus", action: makeNew
                    )
                    .disabled(!actions.makingAvailability.isAvailable)
                    UnavailableReasonMenuItem(
                        availability: actions.makingAvailability, explain: actions.explainMaking
                    )
                }
                if let editable = order.editable, case .userMade(let orderId) = editable.pick {
                    Button(SeriesOrderText.edit(editable.name), systemImage: "pencil") { actions.edit(orderId) }
                }
            }
        } label: {
            label
        }
        .menuOrder(.fixed)
        .buttonStyle(.plain)
        .accessibilityLabel(String(localized: "series.order_switcher_label_ios"))
        .accessibilityValue(order.accessibilityValue)
    }

    /// Whether `option` is the order you follow; setting it, either way, picks it.
    private func isFollowed(_ option: SeriesOrderOption) -> Binding<Bool> {
        Binding(get: { option.pick == order.followed }, set: { _ in actions.choose(option.pick) })
    }

    private var label: some View {
        HStack(spacing: Spacing.xs) {
            Text(order.selectedName)
                .lineLimit(fillsWidth ? nil : 1)
                .multilineTextAlignment(.leading)
            if fillsWidth { Spacer(minLength: 0) }
            Image(systemName: "chevron.up.chevron.down")
                .imageScale(.small)
                .accessibilityHidden(true)
        }
        .font(.subheadline.weight(.semibold))
        .foregroundStyle(Color.luTintInk)
        .padding(.horizontal, Spacing.s)
        .padding(.vertical, Spacing.xs)
        .frame(minHeight: TapTarget.minimum)
        .background(Color.luFill, in: RoundedRectangle(cornerRadius: TapTarget.minimum / 2))
        .overlay {
            // Dashed while you are just looking: shown, not chosen.
            if order.justLooking != nil {
                RoundedRectangle(cornerRadius: TapTarget.minimum / 2)
                    .strokeBorder(Color.luTintInk, style: StrokeStyle(lineWidth: 1.5, dash: [5, 4]))
            }
        }
        .contentShape(Rectangle())
    }
}

/// Every order on offer, searchable, for a series with more than the menu lists. Choosing one closes it.
struct SeriesOrderListSheet: View {
    let order: SeriesOrderPage
    let onChoose: (SeriesOrderPick) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var query = ""

    var body: some View {
        let matches = order.allGroups.matching(query)
        NavigationStack {
            List {
                ForEach(matches) { group in
                    Section(group.title) {
                        ForEach(group.options) { option in
                            SelectableOptionRow(
                                title: option.name,
                                subtitle: option.detail,
                                isSelected: option.pick == order.followed,
                                onSelect: {
                                    dismiss()
                                    onChoose(option.pick)
                                }
                            )
                        }
                    }
                }
                if order.userGroups.contains(where: \.isFromAbove), !matches.isEmpty {
                    Section {} footer: { Text(SeriesOrderText.scopeNote(order.pageName)) }
                }
            }
            .listStyle(.insetGrouped)
            .overlay {
                if matches.isEmpty {
                    ContentUnavailableView(
                        String(localized: "series.order_search_no_matches"), systemImage: "magnifyingglass"
                    )
                }
            }
            .searchable(
                text: $query,
                placement: .navigationBarDrawer(displayMode: .always),
                prompt: Text(SeriesOrderText.search(order.allGroups.flatMap(\.options).count))
            )
            .navigationTitle(String(localized: "series.order_switcher_label_ios"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(String(localized: "common.done")) { dismiss() }
                }
            }
        }
    }
}
