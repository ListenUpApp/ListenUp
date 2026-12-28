import SwiftUI

/// A page about one book: a third says what it is about, and two thirds are a list.
struct SplitPage<Beneath: View, Rows: View>: View {
    let book: BookRow
    let title: String
    let wash: Color
    @ViewBuilder let beneath: Beneath
    @ViewBuilder let list: Rows

    var body: some View {
        HStack(alignment: .top, spacing: 110) {
            VStack(alignment: .leading, spacing: 24) {
                CoverSquare(book: book).frame(width: 410).accessibilityHidden(true)
                Text(title).font(.title2.bold()).padding(.top, Spacing.m).accessibilityAddTraits(.isHeader)
                Text(book.title).foregroundStyle(.secondary).lineLimit(3)
                beneath
            }
            .frame(width: 520, alignment: .leading)
            .frame(maxHeight: .infinity, alignment: .topLeading)
            list.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
        .background { WashView(colour: wash).ignoresSafeArea() }
    }
}

/// Three bars that rise and fall while a book plays, and stand still where motion is reduced or nothing plays.
struct PlayingBars: View {
    let isPlaying: Bool

    var body: some View {
        Image(systemName: "chart.bar.fill")
            .symbolEffect(.variableColor.iterative, options: .repeating, isActive: isPlaying)
            .accessibilityHidden(true)
    }
}
