import Foundation
import Shared

/// Where the guide to setting up a server lives. The address is the shared core's, so every app and
/// both televisions' QR codes name the same page.
enum SetupGuide {
    /// The address as people read and type it.
    static let address = ExportedKotlinPackages.com.calypsan.listenup.client.presentation.connect.SETUP_GUIDE_ADDRESS
    /// The address as a phone opens it.
    static let link = ExportedKotlinPackages.com.calypsan.listenup.client.presentation.connect.SETUP_GUIDE_URL
}
