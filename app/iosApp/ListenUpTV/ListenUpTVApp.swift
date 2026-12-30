import Nuke
import SwiftUI
@preconcurrency import Shared

@main
struct ListenUpTVApp: App {
    init() {
        // Before any view or observer reads it.
        ExportedKotlinPackages.com.calypsan.listenup.client.di.startDependencyInjection()
        ListenUpImagePipeline.install(
            decodedImageLimit: CoverMemory.limit(physicalMemory: ProcessInfo.processInfo.physicalMemory)
        )
        CoverMemory.emptyOnWarning(.shared)
        if !ProfileHost.shared.isOutsideLibraries { ProfileHost.startProfile() }
        ProfileHost.shared.attach()
        Log.info("ListenUp Apple TV app initialized")
    }

    var body: some Scene {
        WindowGroup { RootView() }
    }
}
