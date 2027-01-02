import SwiftUI

/// Where a book sits in reading orders, under its series paths: a link for each order you follow, then one quiet line
/// that counts the others and opens a list of them. Nothing when no order holds the book.
struct BookOrderLines: View {
    let lines: [BookOrderLineItem]
    let otherOrders: [OtherOrderItem]
    /// The page's, not this view's: crossing the two-column width rebuilds these lines, and the list stays open.
    @Binding var isListOpen: Bool

    var body: some View {
        // Always there, so it is still watching once the last line has gone.
        VStack(spacing: 0) {
            if !lines.isEmpty || !otherOrders.isEmpty {
                VStack(spacing: 6) {
                    ForEach(lines) { line in
                        NavigationLink(value: SeriesDestination(id: line.seriesId)) { BookOrderLineLabel(line: line) }
                            .buttonStyle(.plain)
                    }
                    if !otherOrders.isEmpty {
                        OtherOrdersLine(orders: otherOrders, isAlso: !lines.isEmpty, isListOpen: $isListOpen)
                    }
                }
                .padding(.top, Spacing.xxs)
            }
        }
        // The list outlives the line that opened it, so without this it would open by itself when the line came back.
        .onChange(of: otherOrders.isEmpty, initial: true) { _, isEmpty in
            if isEmpty { isListOpen = false }
        }
    }
}

private struct BookOrderLineLabel: View {
    let line: BookOrderLineItem

    var body: some View {
        HStack(spacing: Spacing.xs) {
            Image(systemName: "list.number")
                .foregroundStyle(Color.luTintInk)
                .accessibilityHidden(true)
            Text(BookOrderText.place(line))
                .multilineTextAlignment(.leading)
            Image(systemName: "chevron.right")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(.tertiary)
                .accessibilityHidden(true)
        }
        .font(.subheadline)
        .padding(.horizontal, Spacing.s)
        .padding(.vertical, Spacing.xs)
        .frame(minHeight: TapTarget.minimum)
        .background(Color.luFill, in: RoundedRectangle(cornerRadius: TapTarget.minimum / 2, style: .continuous))
        .contentShape(Rectangle())
    }
}

/// "Also in 2 reading orders ›". Its list is a half-height sheet on iPhone and a popover pointing at the line where the
/// width is regular (HIG, Popovers: "reserve popovers for wide views").
private struct OtherOrdersLine: View {
    let orders: [OtherOrderItem]
    let isAlso: Bool
    @Binding var isListOpen: Bool

    @Environment(\.openSeries) private var openSeries
    @Environment(\.horizontalSizeClass) private var widthClass

    var body: some View {
        Button { isListOpen = true } label: {
            HStack(spacing: 6) {
                Text(BookOrderText.others(orders.count, isAlso: isAlso))
                    .multilineTextAlignment(.center)
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.tertiary)
                    .accessibilityHidden(true)
            }
        }
        .buttonStyle(QuietLineButtonStyle())
        .popover(isPresented: $isListOpen) {
            OtherOrdersList(orders: orders, showsClose: widthClass != .regular) { order in
                isListOpen = false
                openSeries(SeriesDestination(id: order.seriesId, orderId: order.orderId))
            }
            .frame(idealWidth: 380, idealHeight: 420)
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
        }
    }
}

/// Secondary words with no shape of their own until pressed.
private struct QuietLineButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.subheadline)
            .foregroundStyle(.secondary)
            .padding(.horizontal, Spacing.s)
            .frame(minHeight: TapTarget.minimum)
            .background(
                configuration.isPressed ? Color.luFill : Color.clear,
                in: RoundedRectangle(cornerRadius: TapTarget.minimum / 2, style: .continuous)
            )
            .contentShape(Rectangle())
    }
}

/// What Book Detail says about reading orders.
enum BookOrderText {
    /// "Book 4 of 12 in Ultimate Read Order", or "The Ferry and Lucky Tom in Winter, in Order" for a book the order
    /// holds parts of. The order's name is set apart.
    static func place(_ line: BookOrderLineItem) -> AttributedString {
        let sentence = if let parts = names(of: line.parts) {
            String(localized: .bookOrderPartsIn(parts, line.orderName))
        } else {
            String(
                format: String(localized: "book.order_place"), Int32(line.number), Int32(line.total), line.orderName
            )
        }
        var text = AttributedString(sentence)
        if let name = text.range(of: line.orderName, options: .backwards) {
            text[name].font = .subheadline.weight(.semibold).italic()
            text[name].foregroundColor = .luTintInk
        }
        return text
    }

    /// "The Ferry", "The Ferry and Lucky Tom", "The Ferry, Lucky Tom and 7 more"; nil without any.
    static func names(of parts: [String]) -> String? {
        switch parts.count {
        case 0: nil
        case 1: parts[0]
        case 2: String(localized: .bookOrderPartsTwo(parts[0], parts[1]))
        default: String(
            format: String(localized: "book.order_parts_more"), parts[0], parts[1], Int32(parts.count - 2)
        )
        }
    }

    /// "Also in 2 reading orders", or "In 2 reading orders" with no line above it.
    static func others(_ count: Int, isAlso: Bool) -> String {
        switch (isAlso, count) {
        case (true, 1): String(localized: "book.order_also_in_one")
        case (true, _): String(format: String(localized: "book.order_also_in"), Int32(count))
        case (false, 1): String(localized: "book.order_in_one")
        case (false, _): String(format: String(localized: "book.order_in"), Int32(count))
        }
    }

    /// "Book 9 of 18 · by Jess", or "Book 9 of 18" until its maker's profile has synced. Parts of a book go by name.
    static func place(_ order: OtherOrderItem) -> String {
        if let parts = names(of: order.parts) {
            return order.makerName.map { String(localized: .bookOrderRowPartsBy(parts, $0)) } ?? parts
        }
        let number = Int32(order.number), total = Int32(order.total)
        guard let maker = order.makerName else {
            return String(format: String(localized: "book.order_row_place"), number, total)
        }
        return String(format: String(localized: "book.order_row_place_by"), number, total, maker)
    }
}
