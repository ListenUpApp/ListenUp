import SwiftUI

/// The reading orders that hold a book and that you don't follow for it, under the series each was made for. Picking
/// one opens its series page to look at it; nothing here follows an order.
struct OtherOrdersList: View {
    let orders: [OtherOrderItem]
    /// Off in a popover, which closes when you tap away (HIG, Popovers: "Use a Close button for confirmation and
    /// guidance only").
    var showsClose = true
    let onOpen: (OtherOrderItem) -> Void

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                ForEach(OtherOrderGroup.groups(of: orders)) { group in
                    Section(SeriesOrderText.madeFor(group.seriesName)) {
                        ForEach(group.orders) { order in
                            Button { onOpen(order) } label: { OtherOrderRow(order: order) }
                                .foregroundStyle(Color.primary)
                        }
                    }
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle(String(localized: "book.order_list_title_ios"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if showsClose {
                    ToolbarItem(placement: .topBarLeading) {
                        Button(role: .close) { dismiss() }
                    }
                }
            }
        }
    }
}

/// The orders made for one series, in the order the list was given them.
struct OtherOrderGroup: Identifiable, Hashable {
    var id: String { seriesId }
    let seriesId: String
    let seriesName: String
    var orders: [OtherOrderItem]

    static func groups(of orders: [OtherOrderItem]) -> [OtherOrderGroup] {
        orders.reduce(into: []) { groups, order in
            if let index = groups.firstIndex(where: { $0.seriesId == order.seriesId }) {
                groups[index].orders.append(order)
            } else {
                groups.append(OtherOrderGroup(seriesId: order.seriesId, seriesName: order.seriesName, orders: [order]))
            }
        }
    }
}

/// "In-world chronology", "Book 9 of 18 · by Jess", and where you follow it already, if you do.
private struct OtherOrderRow: View {
    let order: OtherOrderItem

    var body: some View {
        HStack(spacing: Spacing.s) {
            VStack(alignment: .leading, spacing: 2) {
                Text(order.name)
                Text(BookOrderText.place(order))
                    .font(.subheadline)
                    .foregroundStyle(Color.secondary)
                if let series = order.followingOn {
                    HStack(alignment: .firstTextBaseline, spacing: Spacing.xxs) {
                        Image(systemName: "checkmark")
                            .imageScale(.small)
                            .fontWeight(.semibold)
                            .accessibilityHidden(true)
                        Text(SeriesOrderText.followingOn(series))
                    }
                    .font(.subheadline)
                    .foregroundStyle(Color.luSuccessInk)
                }
            }
            Spacer(minLength: 0)
            Image(systemName: "chevron.right")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(.tertiary)
                .accessibilityHidden(true)
        }
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}
