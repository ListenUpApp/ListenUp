import Darwin
import SwiftUI
import Testing
import UIKit
@testable import ListenUp

/// One stop VoiceOver would make, read back from a hosted view's accessibility tree.
struct AccessibilityStop: CustomStringConvertible {
    let label: String
    let value: String
    let hint: String
    let traits: UIAccessibilityTraits
    let inputLabels: [String]
    /// The names of the stop's custom actions (the rotor's Actions), in order.
    let customActionNames: [String]
    /// Window coordinates, in points.
    let frame: CGRect
    /// The stop's accessibility identifier, which VoiceOver never speaks; empty when it has none.
    var identifier = ""

    var isSelected: Bool { traits.contains(.selected) }
    var isButton: Bool { traits.contains(.button) }
    var isHeader: Bool { traits.contains(.header) }

    var description: String {
        let actions = customActionNames.isEmpty ? "" : " actions=\(customActionNames)"
        return "\"\(label)\" value=\"\(value)\" traits=\(traits.rawValue) frame=\(frame.integral)\(actions)"
    }
}

/// Hosts a SwiftUI view in a real window, at a chosen Dynamic Type size, and reads back what VoiceOver
/// would find there: the stops, their labels, values, traits and frames. It also captures what was
/// drawn, so a test can measure the contrast of the text it can see.
///
/// SwiftUI builds its accessibility tree only while an assistive technology asks for it, so the harness
/// switches on the same automation mode XCUITest uses (`_AXSSetAutomationEnabled`, test target only — the
/// app never links it). The tree it returns is the one `XCUIApplication` would query: combined rows are
/// one stop, hidden images are absent, and a symbol's default label ("Selected" for `checkmark`) shows up
/// exactly where VoiceOver would speak it.
final class HostedView {
    let window: UIWindow
    private let fit: (CGSize) -> CGSize

    init<Content: View>(
        _ content: Content,
        size: CGSize = CGSize(width: 393, height: 852),
        dynamicTypeSize: DynamicTypeSize = .large,
        appearance: UIUserInterfaceStyle = .light,
        contrast: UIAccessibilityContrast = .normal
    ) async {
        if !(await Self.accessibilityRuntimeHasLoaded()) {
            Issue.record("SwiftUI's accessibility bundle never loaded, so this tree may be empty or a stop short.")
        }
        let root = content
            .environment(\.dynamicTypeSize, dynamicTypeSize)
            .environment(HapticsSettings())
        let host = UIHostingController(rootView: root)
        host.overrideUserInterfaceStyle = appearance
        // Increase Contrast, as the system sets it: dynamic colours resolve their high-contrast variants, and SwiftUI's
        // `colorSchemeContrast` reads `.increased`.
        host.traitOverrides.accessibilityContrast = contrast
        guard let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first else {
            preconditionFailure("The test host has no window scene to host a view in.")
        }
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(origin: .zero, size: size)
        window.overrideUserInterfaceStyle = appearance
        window.rootViewController = host
        window.makeKeyAndVisible()
        self.window = window
        self.fit = { host.sizeThatFits(in: $0) }
        await settle()
    }

    /// The window's bounds less its safe area: the room the content really has. Asymmetric — the closed iPhone Duo's
    /// vertical bar reserves a strip down one edge — so a test measures against this, never `bounds.width` less a
    /// symmetric margin, and never assumes the left inset equals the right.
    var usableBounds: CGRect {
        window.bounds.inset(by: window.safeAreaInsets)
    }

    /// Lets SwiftUI lay out, render, and publish its accessibility nodes.
    func settle() async {
        for _ in 0..<4 {
            window.layoutIfNeeded()
            try? await Task.sleep(for: .milliseconds(60))
        }
    }

    /// Every stop, in tree order.
    var stops: [AccessibilityStop] {
        var found: [AccessibilityStop] = []
        var seen = Set<ObjectIdentifier>()
        collect(window, into: &found, seen: &seen)
        return found
    }

    func stops(labelled label: String) -> [AccessibilityStop] {
        stops.filter { $0.label == label }
    }

    func stop(labelled label: String) -> AccessibilityStop? {
        stops.first { $0.label == label }
    }

    func stops(labelContaining fragment: String) -> [AccessibilityStop] {
        stops.filter { $0.label.contains(fragment) }
    }

    /// The tree as text, for an assertion message that shows what was there instead.
    var tree: String {
        stops.map(\.description).joined(separator: "\n")
    }

    /// Whether anything in the hosted hierarchy scrolls vertically: a scroll view whose content is taller than it is.
    /// The large-text guard for sheets — content that cannot fit must scroll rather than clip.
    var scrollsVertically: Bool {
        scrollViews.contains { $0.contentSize.height > $0.bounds.height + 1 }
    }

    /// Every visible scroll view in the hosted hierarchy, outermost first.
    var scrollViews: [UIScrollView] {
        var found: [UIScrollView] = []
        func walk(_ view: UIView) {
            guard !view.isHidden else { return }
            if let scroll = view as? UIScrollView { found.append(scroll) }
            view.subviews.forEach(walk)
        }
        walk(window)
        return found
    }

    /// The navigation bar on screen, for what its items hide.
    var navigationBar: UINavigationBar? {
        func find(_ view: UIView) -> UINavigationBar? {
            view.isHidden ? nil : view as? UINavigationBar ?? view.subviews.lazy.compactMap(find).first
        }
        return find(window)
    }

    /// Where each row of the hosted list is, top to bottom, in window coordinates. Headers and footers aren't rows.
    var listRowFrames: [CGRect] {
        scrollViews
            .compactMap { $0 as? UICollectionView }
            .flatMap(\.visibleCells)
            .map { $0.convert($0.bounds, to: nil) }
            .sorted { $0.minY < $1.minY }
    }

    /// Activates the first stop labelled `label` as VoiceOver's double tap would, and reports whether it took. Lets a
    /// test press a button through the accessibility tree instead of reaching into the view.
    @discardableResult
    func activate(labelled label: String) -> Bool {
        var seen = Set<ObjectIdentifier>()
        guard let element = element(labelled: label, in: window, seen: &seen) else { return false }
        return element.accessibilityActivate()
    }

    /// Runs the custom action `name` of the first stop labelled `label`, as VoiceOver's Actions rotor would, and reports
    /// whether it was there.
    @discardableResult
    func perform(_ name: String, onStopLabelled label: String) -> Bool {
        var seen = Set<ObjectIdentifier>()
        let actions = element(labelled: label, in: window, seen: &seen)?.accessibilityCustomActions ?? []
        guard let action = actions.first(where: { $0.name == name }) else { return false }
        return action.actionHandler?(action) ?? false
    }

    /// Opens the press-and-hold menu of the list row or card holding the first stop labelled `label`, as a long press
    /// would, and reports whether there was one to open.
    @discardableResult
    func openContextMenu(onStopLabelled label: String) -> Bool {
        let present = Selector(("_presentMenuAtLocation:"))
        typealias Present = @convention(c) (NSObject, Selector, CGPoint) -> Void
        guard let frame = stop(labelled: label)?.frame else { return false }
        let point = CGPoint(x: frame.midX, y: frame.midY)
        let listMenus = scrollViews.compactMap { ($0 as? UICollectionView)?.contextMenuInteraction }
        for menu in listMenus + contextMenus(at: point) {
            guard let view = menu.view, menu.responds(to: present) else { continue }
            unsafeBitCast(menu.method(for: present), to: Present.self)(menu, present, view.convert(point, from: nil))
            return true
        }
        return false
    }

    /// The menus attached to the views under `point`, innermost first.
    private func contextMenus(at point: CGPoint) -> [UIContextMenuInteraction] {
        var found: [UIContextMenuInteraction] = []
        func walk(_ view: UIView) {
            guard !view.isHidden, view.bounds.contains(view.convert(point, from: nil)) else { return }
            view.subviews.reversed().forEach(walk)
            found += view.interactions.compactMap { $0 as? UIContextMenuInteraction }
        }
        walk(window)
        return found
    }

    /// Raises the first adjustable stop labelled `label` one step, as VoiceOver's swipe up would, and reports whether one
    /// was found.
    @discardableResult
    func increment(adjustableLabelled label: String) -> Bool {
        var seen = Set<ObjectIdentifier>()
        guard let element = element(labelled: label, in: window, seen: &seen, adjustable: true) else { return false }
        element.accessibilityIncrement()
        return true
    }

    private func element(
        labelled label: String, in object: NSObject, seen: inout Set<ObjectIdentifier>, adjustable: Bool = false
    ) -> NSObject? {
        guard seen.insert(ObjectIdentifier(object)).inserted else { return nil }
        if let view = object as? UIView, view.isHidden || view.alpha == 0 { return nil }
        if object.accessibilityElementsHidden { return nil }
        if object.isAccessibilityElement {
            let matches = object.accessibilityLabel == label
                && (!adjustable || object.accessibilityTraits.contains(.adjustable))
            return matches ? object : nil
        }
        let children = accessibilityChildren(of: object)
        let next = children.isEmpty ? ((object as? UIView)?.subviews ?? []) : children
        for child in next {
            if let found = element(labelled: label, in: child, seen: &seen, adjustable: adjustable) { return found }
        }
        return nil
    }

    /// The SwiftUI-measured height of the hosted content at the window's width.
    func fittingHeight() -> CGFloat {
        fit(CGSize(width: window.bounds.width, height: .greatestFiniteMagnitude)).height
    }

    /// The view the keyboard is for.
    var firstResponder: UIView? {
        func find(_ view: UIView) -> UIView? {
            view.isFirstResponder ? view : view.subviews.lazy.compactMap(find).first
        }
        return find(window)
    }

    func close() {
        window.isHidden = true
        window.rootViewController = nil
    }

    private func collect(_ object: NSObject, into found: inout [AccessibilityStop], seen: inout Set<ObjectIdentifier>) {
        guard seen.insert(ObjectIdentifier(object)).inserted else { return }
        if let view = object as? UIView, view.isHidden || view.alpha == 0 { return }
        if object.accessibilityElementsHidden { return }
        if object.isAccessibilityElement {
            found.append(AccessibilityStop(
                label: object.accessibilityLabel ?? "",
                value: object.accessibilityValue ?? "",
                hint: object.accessibilityHint ?? "",
                traits: object.accessibilityTraits,
                inputLabels: object.accessibilityUserInputLabels ?? [],
                customActionNames: (object.accessibilityCustomActions ?? []).map(\.name),
                frame: object.accessibilityFrame,
                identifier: identifier(of: object)
            ))
            return
        }
        let children = accessibilityChildren(of: object)
        if !children.isEmpty {
            for child in children { collect(child, into: &found, seen: &seen) }
        } else if let view = object as? UIView {
            for subview in view.subviews { collect(subview, into: &found, seen: &seen) }
        }
    }

    /// SwiftUI's nodes answer to the identifier without declaring the protocol for it.
    private func identifier(of object: NSObject) -> String {
        let getter = #selector(getter: UIAccessibilityIdentification.accessibilityIdentifier)
        guard object.responds(to: getter) else { return "" }
        return object.perform(getter)?.takeUnretainedValue() as? String ?? ""
    }

    private func accessibilityChildren(of object: NSObject) -> [NSObject] {
        if let elements = object.accessibilityElements as? [NSObject], !elements.isEmpty { return elements }
        let count = object.accessibilityElementCount()
        guard count != NSNotFound, count > 0 else { return [] }
        return (0..<count).compactMap { object.accessibilityElement(at: $0) as? NSObject }
    }

    private static var accessibilityRuntime: Task<Bool, Never>?

    /// Whether SwiftUI's accessibility bundle — the code that publishes a hosting view's tree — is in this process.
    static var isSwiftUIAccessibilityLoaded: Bool {
        let bundle = "/System/Library/AccessibilityBundles/SwiftUI.axbundle/SwiftUI"
        guard let handle = dlopen(bundle, RTLD_NOLOAD | RTLD_LAZY) else { return false }
        dlclose(handle)
        return true
    }

    /// Turns on accessibility automation for this test process, as XCUITest does for an app under test, then waits
    /// for the system to load SwiftUI's accessibility bundle into it.
    ///
    /// The bundles arrive on a background thread, seconds after automation is switched on: about 4 s on a Mac at the
    /// desk, and 30 s or more on a CI runner where a thousand other tests are starting at once. A tree read before
    /// they land can come back empty, or a stop short with stale frames, and every hosted tree changes when they do.
    /// So the first hosted view waits, and each later one finds them already there.
    private static func accessibilityRuntimeHasLoaded() async -> Bool {
        if let accessibilityRuntime { return await accessibilityRuntime.value }
        let loading = Task {
            enableAutomation()
            let deadline = ContinuousClock.now + .seconds(90)
            while !isSwiftUIAccessibilityLoaded, ContinuousClock.now < deadline {
                try? await Task.sleep(for: .milliseconds(50))
            }
            return isSwiftUIAccessibilityLoaded
        }
        accessibilityRuntime = loading
        return await loading.value
    }

    private static func enableAutomation() {
        guard let handle = dlopen("/usr/lib/libAccessibility.dylib", RTLD_NOW) else { return }
        typealias SetEnabled = @convention(c) (Bool) -> Void
        for name in ["_AXSSetAutomationEnabled", "_AXSApplicationAccessibilitySetEnabled"] {
            if let symbol = dlsym(handle, name) {
                unsafeBitCast(symbol, to: SetEnabled.self)(true)
            }
        }
    }
}

// MARK: - Drawn contrast

/// The contrast of what was actually drawn, measured from the window's own pixels with the WCAG formula
/// `SRGBColor` implements — the measurement the audit took from screenshots, made repeatable.
struct DrawnContrast {
    private let pixels: [UInt8]
    private let width: Int
    private let height: Int
    private let scale: CGFloat

    /// `composited` captures what the screen would show, glass included: Liquid Glass is drawn by the render
    /// server, which `layer.render` never sees (a toolbar's glass capsule comes back as the page behind it).
    init(_ hosted: HostedView, composited: Bool = false) {
        let window = hosted.window
        let format = UIGraphicsImageRendererFormat(for: window.traitCollection)
        format.opaque = true
        let image = UIGraphicsImageRenderer(bounds: window.bounds, format: format).image { context in
            if composited {
                window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
            } else {
                window.layer.render(in: context.cgContext)
            }
        }
        let cgImage = image.cgImage!
        width = cgImage.width
        height = cgImage.height
        scale = CGFloat(cgImage.width) / window.bounds.width
        var buffer = [UInt8](repeating: 0, count: width * height * 4)
        buffer.withUnsafeMutableBytes { bytes in
            let context = CGContext(
                data: bytes.baseAddress, width: cgImage.width, height: cgImage.height, bitsPerComponent: 8,
                bytesPerRow: cgImage.width * 4, space: CGColorSpace(name: CGColorSpace.sRGB)!,
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            )
            context?.draw(cgImage, in: CGRect(x: 0, y: 0, width: cgImage.width, height: cgImage.height))
        }
        pixels = buffer
    }

    /// Each line of text inside `rect` (window points), top to bottom, as the strongest contrast any of its
    /// pixels reaches against the region's background — the most common colour in it. Antialiased edges
    /// only ever lower a pixel's contrast, so a glyph's stem carries the colour the text was set in.
    func textLines(in rect: CGRect) -> [Double] {
        let region = pixelRect(rect)
        guard region.width > 0, region.height > 0 else { return [] }
        let background = dominantColour(in: region)
        var rowContrast: [Double] = []
        for y in region.minY..<region.maxY {
            var strongest = 1.0
            for x in region.minX..<region.maxX {
                strongest = max(strongest, colour(x, y).contrastRatio(against: background))
            }
            rowContrast.append(strongest)
        }
        // A row belongs to a line when anything in it stands off the background; blank rows separate lines.
        var lines: [Double] = []
        var current: Double?
        for value in rowContrast {
            if value > 1.25 {
                current = max(current ?? 1, value)
            } else if let line = current {
                lines.append(line)
                current = nil
            }
        }
        if let line = current { lines.append(line) }
        return lines
    }

    /// The strongest contrast anything inside `rect` reaches against the region's background.
    func strongestInk(in rect: CGRect) -> Double {
        textLines(in: rect).max() ?? 1
    }

    /// The background inside `rect` (window points): the most common colour drawn there.
    func background(in rect: CGRect) -> SRGBColor {
        dominantColour(in: pixelRect(rect))
    }

    /// A region of the capture, in pixels.
    private struct PixelRegion {
        let minX: Int, minY: Int, maxX: Int, maxY: Int
        var width: Int { max(0, maxX - minX) }
        var height: Int { max(0, maxY - minY) }
    }

    private func pixelRect(_ rect: CGRect) -> PixelRegion {
        PixelRegion(
            minX: max(0, Int((rect.minX * scale).rounded())),
            minY: max(0, Int((rect.minY * scale).rounded())),
            maxX: min(width, Int((rect.maxX * scale).rounded())),
            maxY: min(height, Int((rect.maxY * scale).rounded()))
        )
    }

    private func colour(_ x: Int, _ y: Int) -> SRGBColor {
        let offset = (y * width + x) * 4
        return SRGBColor(
            red: Double(pixels[offset]) / 255,
            green: Double(pixels[offset + 1]) / 255,
            blue: Double(pixels[offset + 2]) / 255
        )
    }

    private func dominantColour(in region: PixelRegion) -> SRGBColor {
        var counts: [UInt32: Int] = [:]
        for y in region.minY..<region.maxY {
            for x in region.minX..<region.maxX {
                let offset = (y * width + x) * 4
                let key = UInt32(pixels[offset]) << 16 | UInt32(pixels[offset + 1]) << 8 | UInt32(pixels[offset + 2])
                counts[key, default: 0] += 1
            }
        }
        let key = counts.max { $0.value < $1.value }?.key ?? 0xFFFFFF
        return SRGBColor(
            red: Double((key >> 16) & 0xFF) / 255,
            green: Double((key >> 8) & 0xFF) / 255,
            blue: Double(key & 0xFF) / 255
        )
    }
}
