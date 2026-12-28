import SwiftUI
import ListenupContract
@preconcurrency import Shared

/// Where in the library they are.
@Observable
final class LibraryPlaces {
    enum Place: Hashable { case person, home, nowPlaying, books }

    var place = Place.home
    /// The books opened on the way, for each place that leads to them.
    var fromHome: [BookRoute] = []
    var fromBooks: [BookRoute] = []

    struct BookRoute: Hashable { let bookId: String }

    func open(_ bookId: String) {
        let route = BookRoute(bookId: bookId)
        if place == .books {
            if fromBooks.last != route { fromBooks.append(route) }
        } else {
            place = .home
            if fromHome.last != route { fromHome.append(route) }
        }
    }

    func openBooks() {
        fromHome = []
        fromBooks = []
        place = .books
    }
}

/// Every place in the app, in Apple's own sidebar. Back opens it, and from there leaves the app.
struct LibraryTabs: View {
    /// Whether the sign-in has lapsed. The library stays; new things wait.
    let isSignedOut: Bool

    @State private var person = PersonObserver()
    @State private var places = LibraryPlaces()
    @State private var player = TelevisionPlayer.current

    var body: some View {
        TabView(selection: $places.place) {
            Tab(value: LibraryPlaces.Place.person) {
                YourPage(person: person.face)
            } label: {
                Label {
                    Text(person.face.firstName.isEmpty ? person.face.shownName : person.face.firstName)
                } icon: {
                    Image(systemName: "person.crop.circle.fill")
                }
            }
            Tab(String(localized: "common.home"), systemImage: "house.fill", value: LibraryPlaces.Place.home) {
                NavigationStack(path: $places.fromHome) {
                    HomeView(isSignedOut: isSignedOut).opensBooks()
                }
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
                    NavigationStack(path: $places.fromBooks) {
                        BooksView(isSignedOut: isSignedOut).opensBooks()
                    }
                }
            }
        }
        .tabViewStyle(.sidebarAdaptable)
        .onPlayPauseCommand { if player.observer.isVisible { player.observer.primaryAction() } }
        .fullScreenCover(isPresented: $player.isOpen) { PlayerView(player: player).background(.black) }
        .signInAgain(isPresented: $player.isSigningIn, isSignedOut: isSignedOut)
        .environment(places)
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

private extension View {
    func opensBooks() -> some View {
        navigationDestination(for: LibraryPlaces.BookRoute.self) { BookView(bookId: $0.bookId).id($0.bookId) }
    }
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

/// The open person's own page: changing to somebody else, and signing out.
private struct YourPage: View {
    let person: ProfileFaceValue

    @State private var asksToSignOut = false
    /// Switching stops the book, so it asks while one plays.
    @State private var asksToSwitch = false

    var body: some View {
        HStack(alignment: .top, spacing: 100) {
            VStack(alignment: .leading, spacing: 32) {
                FaceView(face: person, size: 200)
                Text(person.shownName).font(.title2.bold()).accessibilityAddTraits(.isHeader)
                Spacer()
                Text(String(localized: "tv.settings_elsewhere")).foregroundStyle(.secondary)
            }
            .frame(width: 560, alignment: .leading)
            VStack(spacing: 24) {
                row(String(localized: "profiles.menu_switch")) {
                    if TelevisionPlayer.isListening {
                        asksToSwitch = true
                    } else {
                        IosProfiles.shared.screens.switchProfile()
                    }
                }
                row(String(localized: "tv.sign_out_of")) { asksToSignOut = true }
            }
            .focusSection()
        }
        .padding(.top, 100)
        .frame(maxHeight: .infinity, alignment: .top)
        .alert(String(localized: "tv.switch_question").titleStyled, isPresented: $asksToSwitch) {
            Button(String(localized: "profiles.menu_switch").titleStyled) {
                IosProfiles.shared.screens.switchProfile()
            }
            Button(String(localized: "common.cancel"), role: .cancel) {}
        } message: {
            Text(String(localized: "tv.switch_text"))
        }
        .alert(String(localized: "tv.sign_out_of").titleStyled, isPresented: $asksToSignOut) {
            Button(String(localized: "common.sign_out").titleStyled, role: .destructive) {
                IosProfiles.shared.screens.signOut()
            }
            Button(String(localized: "common.cancel"), role: .cancel) {}
        } message: {
            Text(
                IosProfiles.shared.screens.isShared
                    ? String(localized: "tv.sign_out_text_shared") : String(localized: "tv.sign_out_text")
            )
        }
    }

    private func row(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title.titleStyled).frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// The line over a page when the sign-in has lapsed, with the way back in, and whatever else the page has to say there.
struct SignInAgain<Extra: View>: View {
    let isSignedOut: Bool
    @ViewBuilder let extra: Extra

    @State private var isSigningIn = false

    var body: some View {
        HStack(spacing: 32) {
            Spacer()
            if isSignedOut {
                Text(String(localized: "shell.session_lapsed_title")).foregroundStyle(.secondary)
                Button(String(localized: "auth.sign_in").titleStyled) { isSigningIn = true }
            } else {
                extra
            }
        }
        .focusSection()
        .signInAgain(isPresented: $isSigningIn, isSignedOut: isSignedOut)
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
                SignInView(welcome: welcome, isInLibrary: !isSignedOut).background(.black)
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
