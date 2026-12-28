import SwiftUI
@preconcurrency import Shared

@main
struct ListenUpTVApp: App {
    init() {
        // Before any view or observer reads it.
        ExportedKotlinPackages.com.calypsan.listenup.client.di.startDependencyInjection()
        ListenUpImagePipeline.install()
        KoinHelper.shared.getSignInDecision().start()
        ImageServerBase.shared.startObserving(KoinHelper.shared.getServerConfig())
        Task { try? await KoinHelper.shared.initializeLocalPreferences() }
        Log.info("ListenUp Apple TV app initialized")
    }

    var body: some Scene {
        WindowGroup { RootView() }
    }
}
