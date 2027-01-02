import SwiftUI
@preconcurrency import Shared

/// Their own shelves, to look at. Making and naming them is for a phone or the web.
struct AllShelvesView: View {
    /// Whether the sign-in has lapsed. The library stays; new things wait.
    let isSignedOut: Bool

    @State private var observer = AllShelvesObserver()
    @Environment(LibraryPlaces.self) private var places
    @FocusState private var focused: String?
    @State private var wash = CoverWash()

    var body: some View {
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background { WashView(colour: wash.colour).ignoresSafeArea() }
            .keepsFocus($focused, in: [observer.page.shelves.map(\.id)])
            .task(id: focused) { await wash.follow(observer.page.shelves.first { $0.id == focused }?.covers.first) }
    }

    @ViewBuilder
    private var content: some View {
        switch observer.page {
        case .loading: ProgressView().accessibilityLabel(String(localized: "tv.loading_books_a11y")).focusable()
        case .failed where isSignedOut: SignedOutPage()
        case .shelves(let shelves) where shelves.isEmpty && isSignedOut: SignedOutPage()
        case .failed:
            MessageView(
                title: String(localized: "home.couldnt_load_shelves"), text: String(localized: "tv.failed_text")
            ) {
                Button(String(localized: "common.try_again").titleStyled) { observer.tryAgain() }
            }
        case .shelves(let shelves) where shelves.isEmpty:
            MessageView(
                symbol: "books.vertical.fill",
                title: String(localized: "library.you_dont_have_any_shelves").titleStyled,
                text: String(localized: "tv.shelves_empty")
            ) {}
            .focusable()
        case .shelves(let shelves):
            ScrollView {
                SignInAgain(isSignedOut: isSignedOut) {}
                LazyVGrid(columns: .television(4), spacing: 48) {
                    ForEach(shelves) { shelf in
                        HomeShelfView(shelf: shelf) { places.open(.shelf(shelf.id)) }
                            .focused($focused, equals: shelf.id)
                    }
                }
                .padding(.top, 60)
            }
            .scrollClipDisabled()
        }
    }
}

@Observable
final class AllShelvesObserver {
    enum Page: Equatable {
        case loading
        case failed
        case shelves([HomeShelf])

        var shelves: [HomeShelf] { if case .shelves(let shelves) = self { shelves } else { [] } }
    }

    private(set) var page: Page = .loading

    private let viewModel: MyShelvesViewModel
    private let bridge = FlowBridge()

    init(viewModel: MyShelvesViewModel = KoinHelper.shared.getMyShelvesViewModel()) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.state) { [weak self] state in
            let next: Page = switch state.sealedType() {
            case .loading: .loading
            case .error: .failed
            case .ready(let ready): .shelves(ready.value.shelves.map { HomeShelf($0) })
            }
            if next != self?.page { self?.page = next }
        }
    }

    func tryAgain() { viewModel.refresh() }
}
