import SwiftUI

/// Where a book sits in reading orders, under its series paths: a link for each order you follow, then one quiet line
/// counting the others. Nothing when no order holds the book.
struct BookOrderLines: View {
    let lines: [BookOrderLineItem]
    let otherOrderCount: Int

    var body: some View {
        if !lines.isEmpty || otherOrderCount > 0 {
            VStack(spacing: 6) {
                ForEach(lines) { line in
                    NavigationLink(value: SeriesDestination(id: line.seriesId)) { BookOrderLineLabel(line: line) }
                        .buttonStyle(.plain)
                }
                if otherOrderCount > 0 {
                    Text(BookOrderText.others(otherOrderCount, isAlso: !lines.isEmpty))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .frame(minHeight: TapTarget.minimum)
                }
            }
            .padding(.top, Spacing.xxs)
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
        .padding(.horizontal, 14)
        .padding(.vertical, Spacing.xs)
        .frame(minHeight: TapTarget.minimum)
        .background(Color.luFill, in: RoundedRectangle(cornerRadius: TapTarget.minimum / 2, style: .continuous))
        .contentShape(Rectangle())
    }
}

/// What Book Detail says about reading orders.
enum BookOrderText {
    /// "Book 4 of 12 in Ultimate Read Order", with the order's name set apart.
    static func place(_ line: BookOrderLineItem) -> AttributedString {
        let format = String(localized: "book.order_place")
        var text = AttributedString(String(format: format, Int32(line.number), Int32(line.total), line.orderName))
        if let name = text.range(of: line.orderName, options: .backwards) {
            text[name].font = .subheadline.weight(.semibold).italic()
            text[name].foregroundColor = .luTintInk
        }
        return text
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
}
