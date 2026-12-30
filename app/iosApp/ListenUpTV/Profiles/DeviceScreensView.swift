import SwiftUI
@preconcurrency import Shared

/// Everything the television shows while nobody's library is open. Only the sign-in may read the open graph.
///
/// One page follows another without a fade: tvOS gives no focus to digits that aren't visible yet, and with the focus
/// nowhere Back would leave the app.
struct DeviceScreensView: View {
    @State private var observer = DeviceScreensObserver()
    @State private var isAdding = false

    var body: some View {
        ZStack {
            switch observer.screen {
            case .library:
                OpeningLibraryView(face: nil)
            case .opening(let face):
                OpeningLibraryView(face: face)
            case .people(let people):
                PeopleView(people: people, actions: observer.people, onForgot: forgot, isAdding: $isAdding)
            case .enterPin(let pin):
                EnterPinView(
                    pin: pin, onPin: observer.enterPin, onTryAgain: observer.tryPinAgain, onBack: observer.back
                )
            case .enterPassword(let password):
                EnterPasswordView(password: password, onPassword: observer.enterPassword, onBack: observer.back)
            // Resetting a password is done on a phone or the web, so nothing here leads to it.
            case .resetPassword:
                OpeningLibraryView(face: nil).onAppear(perform: observer.back)
            case .signIn:
                JoinView(onSignedIn: observer.signedIn, onBack: observer.back)
            case .finishSignIn(let isChecking, let isOffline):
                if isChecking {
                    OpeningLibraryView(face: nil)
                } else {
                    FinishSignInView(isOffline: isOffline, onTryAgain: observer.signedIn, onBack: observer.back)
                }
            case .makePin(let face):
                MakePinView(face: face, onLook: observer.signedIn, onBack: observer.back)
            case .choosePin(let pin):
                ChoosePinView(
                    pin: pin, onPin: observer.choosePin, onKeepAdding: observer.keepAdding,
                    onStopAdding: observer.stopAdding, onBack: observer.back
                )
            }
        }
    }

    /// The system's page for digits has no room for a button, so a forgotten PIN starts from the faces.
    private func forgot(_ id: String) {
        observer.people.choose(id)
        observer.forgotPin()
    }
}

/// Someone's photo as this device keeps it, or their initials on their colour.
struct FaceView: View {
    let face: ProfileFaceValue
    let size: CGFloat

    var body: some View {
        Group {
            if let photo = face.photo {
                KeptPhoto(photo: photo, size: size) { initials }
            } else {
                initials
            }
        }
        .accessibilityHidden(true)
    }

    private var initials: some View {
        Circle()
            .fill(AvatarPalette.fill(forKey: face.userId))
            .frame(width: size, height: size)
            .overlay {
                Text(face.initials)
                    .font(.system(size: size * 0.38, weight: .semibold)) // decorative fixed size
                    .foregroundStyle(AvatarPalette.initialsInk)
            }
    }
}

/// On the way to a library: a face, and words once it takes longer than a moment.
struct OpeningLibraryView: View {
    let face: ProfileFaceValue?

    private enum Wait { case none, opening, slow }
    @State private var wait = Wait.none

    var body: some View {
        VStack(spacing: 40) {
            if let face { FaceView(face: face, size: 200) }
            if wait != .none {
                ProgressView()
                if let words { Text(words) }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        // Keeps the focus for the page that follows. Lost here, it stays lost, and Back leaves the app.
        .focusable()
        .task(id: face) {
            wait = .none
            for (next, after) in [(Wait.opening, Duration.seconds(1)), (.slow, .seconds(3))] {
                do { try await Task.sleep(for: after) } catch { return }
                wait = next
                if let words { VoiceOverAnnouncement.post(words) }
            }
        }
    }

    private var words: String? {
        switch wait {
        case .none: nil
        case .slow: String(localized: "profiles.opening_slow")
        case .opening:
            face.map {
                $0.firstName.isEmpty
                    ? String(localized: "profiles.opening_unnamed") : String(localized: .profilesOpening($0.firstName))
            }
        }
    }
}
