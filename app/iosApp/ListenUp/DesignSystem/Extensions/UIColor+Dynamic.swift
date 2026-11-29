import UIKit

extension UIColor {
    /// A colour that resolves per appearance: the one way the app builds a trait-dependent `UIColor`.
    ///
    /// The provider is `@Sendable`, so it is nonisolated. SwiftUI resolves colours on its async render thread
    /// (iOS 27.3), and a provider written as a plain closure inherits the target's default `MainActor` isolation and
    /// traps there (#1806). Everything a provider calls must be nonisolated too; the compiler enforces it.
    /// The `dynamic_color_outside_factory` SwiftLint rule keeps raw `UIColor { traits in }` out of the app.
    nonisolated static func dynamic(_ provider: @escaping @Sendable (UITraitCollection) -> UIColor) -> UIColor {
        UIColor(dynamicProvider: provider)
    }
}
