import SwiftUI
import ListenupContract
@preconcurrency import Shared

/// Every place in the app, in Apple's own sidebar. Back opens it, and from there leaves the app.
struct LibraryTabs: View {
    /// Whether the sign-in has lapsed. The library stays; new things wait.
    let isSignedOut: Bool

    @State private var person = PersonObserver()
    @State private var places = LibraryPlaces()
    @State private var bookMenu = BookMenuObserver()
    @State private var player = TelevisionPlayer.current

    var body: some View {
        TabView(selection: $places.place) {
            Tab(value: LibraryPlaces.Place.person) {
                YourPage(person: person.face, isSignedOut: isSignedOut)
            } label: {
                Label {
                    Text(person.face.firstName.isEmpty ? person.face.shownName : person.face.firstName)
                } icon: {
                    Image(systemName: "person.crop.circle.fill")
                }
            }
            Tab(
                String(localized: "common.search"), systemImage: "magnifyingglass", value: LibraryPlaces.Place.search
            ) {
                PlaceStack(place: .search) { SearchView() }
            }
            Tab(String(localized: "common.home"), systemImage: "house.fill", value: LibraryPlaces.Place.home) {
                PlaceStack(place: .home) { HomeView(isSignedOut: isSignedOut) }
            }
            if player.observer.isVisible {
                Tab(
                    String(localized: "player.np_now_playing_ios"), systemImage: "chart.bar.fill",
                    value: LibraryPlaces.Place.nowPlaying
                ) {
                    // Never seen: the place opens the player over wherever they were.
                    Color.clear.focusable()
                }
            }
            TabSection(String(localized: "common.library")) {
                Tab(
                    String(localized: "library.books"), systemImage: "book.closed.fill",
                    value: LibraryPlaces.Place.books
                ) {
                    PlaceStack(place: .books) { BooksView(isSignedOut: isSignedOut) }
                }
                Tab(
                    String(localized: "library.series"), systemImage: "square.stack.fill",
                    value: LibraryPlaces.Place.series
                ) {
                    PlaceStack(place: .series) { AllSeriesView(isSignedOut: isSignedOut) }
                }
                Tab(
                    String(localized: "library.authors"), systemImage: "person.fill",
                    value: LibraryPlaces.Place.authors
                ) {
                    PlaceStack(place: .authors) { ContributorsView(role: .author, isSignedOut: isSignedOut) }
                }
                Tab(
                    String(localized: "library.narrators"), systemImage: "mic.fill",
                    value: LibraryPlaces.Place.narrators
                ) {
                    PlaceStack(place: .narrators) { ContributorsView(role: .narrator, isSignedOut: isSignedOut) }
                }
                Tab(
                    String(localized: "profile.shelves"), systemImage: "books.vertical.fill",
                    value: LibraryPlaces.Place.shelves
                ) {
                    PlaceStack(place: .shelves) { AllShelvesView(isSignedOut: isSignedOut) }
                }
            }
        }
        .tabViewStyle(.sidebarAdaptable)
        .onPlayPauseCommand { if player.observer.isVisible { player.observer.primaryAction() } }
        .fullScreenCover(isPresented: $player.isOpen) { PlayerView(player: player).background(.black) }
        .signInAgain(isPresented: $player.isSigningIn, isSignedOut: isSignedOut)
        .environment(places)
        .environment(\.isSignedOut, isSignedOut)
        .environment(bookMenu)
        // Something they asked for and didn't get, a rating that wasn't saved for example, is said over any page.
        .errorAlertHost(.shared, isFrontWindow: true)
        .onAppear { GlobalErrorObserver.activate() }
        .onChange(of: places.place) { before, now in
            guard now == .nowPlaying else { return }
            places.place = before
            player.isOpen = true
        }
        .onChange(of: player.observer.closesNowPlaying) {
            if player.observer.closesNowPlaying { player.isOpen = false }
        }
    }
}

extension EnvironmentValues {
    /// Whether the sign-in of whoever's library is open has lapsed, for a page opened on the way.
    @Entry var isSignedOut = false
}

/// Whose library is open.
@Observable
final class PersonObserver {
    private(set) var face = ProfileFaceValue(id: "", name: "", firstName: "", userId: "")

    private let bridge = FlowBridge()

    init(users: UserRepository = KoinHelper.shared.getUserRepository()) {
        bridge.bind(users.observeCurrentUser()) { [weak self] user in
            guard let user else { return }
            let name = user.displayName
            self?.face = ProfileFaceValue(
                id: user.idString, name: name, firstName: name.split(separator: " ").first.map(String.init) ?? "",
                userId: user.idString
            )
        }
    }
}

/// The line over a page when the sign-in has lapsed, with the way back in, and whatever else the page has to say there.
struct SignInAgain<Extra: View>: View {
    let isSignedOut: Bool
    @ViewBuilder let extra: Extra

    var body: some View {
        HStack(spacing: 32) {
            Spacer()
            if isSignedOut {
                Text(String(localized: "shell.session_lapsed_title")).foregroundStyle(.secondary)
                SignInButton()
            } else {
                extra
            }
        }
        .focusSection()
    }
}

/// Opens the way back in, over the whole library: the page it is on may change as soon as they are in.
struct SignInButton: View {
    var body: some View {
        Button(String(localized: "auth.sign_in").titleStyled) { TelevisionPlayer.current.isSigningIn = true }
    }
}

/// In place of a page that has nothing to show, for somebody whose sign-in has lapsed.
struct SignedOutPage: View {
    var body: some View {
        MessageView(
            symbol: "person.crop.circle.badge.exclamationmark",
            title: String(localized: "shell.session_lapsed_title").titleStyled,
            text: String(localized: "tv.cause_auth_session_expired")
        ) { SignInButton() }
    }
}

/// The way back in for somebody whose sign-in has lapsed, over whatever page they are on.
private struct SigningInAgain: ViewModifier {
    @Binding var isPresented: Bool
    let isSignedOut: Bool

    @State private var welcome = WelcomeHold()

    func body(content: Content) -> some View {
        content
            .fullScreenCover(isPresented: $isPresented) {
                SignInView(welcome: welcome, isInLibrary: !isSignedOut, offersOtherServer: false)
                    .background(.black)
            }
            .onChange(of: isSignedOut || welcome.isCodeOnScreen) { _, isStillNeeded in
                if !isStillNeeded { isPresented = false }
            }
    }
}

extension View {
    func signInAgain(isPresented: Binding<Bool>, isSignedOut: Bool) -> some View {
        modifier(SigningInAgain(isPresented: isPresented, isSignedOut: isSignedOut))
    }
}
