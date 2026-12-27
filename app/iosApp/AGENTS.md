# AGENTS.md — iOS App (`iosApp`)

Operational rules for building the native iOS client (`CLAUDE.md` is symlinked to this file). These **override** any Android-shaped UI or presentation assumptions inherited from the root `AGENTS.md` when working under `iosApp/`. The *why* behind each rule, and the shared/native boundary, are described inline below.

> **Mental model:** iOS is its own app. It shares ListenUp's *brain* (domain, data, sync,
> contract) and builds its own *body* (presentation + UI) the way Apple intends. We
> reference Android for implementation clues — never for look, structure, or standards.

## Philosophy & parity

1. **Feature parity is mandatory; presentation is native Apple/HIG first.** Per the root `AGENTS.md`, every feature and bug fix ships with parity across Android, iOS, and Web — never skip a capability on iOS. **Presentation and interaction**, however, are never a 1:1 port of Android layouts, chrome, or Compose idioms: screens may fold into sheets, popovers, or inspectors as iOS requires while delivering the same user capability.
2. **Each platform is built the best, most idiomatic way for itself.** A first-class native
   experience outranks code-sharing. Sharing is the means, not the goal.
3. **Reference Android for implementation clues only** — never look, structure, or
   standards. New screens, or screens folded into sheets, as iOS requires.

## Architecture & the sharing boundary

4. **Share the core, build the surface native — and the surface is two layers.**
   - *Shared Kotlin core (`sharedLogic`/contract):* domain models, repositories, sync engine,
     `AppError`, local-DB source-of-truth, RPC contract.
   - *Shared Swift core (Apple-platform-agnostic):* native `@Observable` state objects, the
     KMP/Swift Export seam, and platform-neutral logic (`AudioEngine`, position math, segment/chapter
     math). No `import UIKit`-only assumptions here; gate anything platform-specific behind
     `#if os(...)`. **This layer is destined to be shared with macOS and watchOS** (see below).
   - *Platform-specific UI & integration:* SwiftUI views tuned per platform, plus
     platform-only surfaces (Live Activities, lock screen, menu-bar/Now Playing variants).
   - The Kotlin MVI `*ViewModel`s are **optional** on iOS. Bind one directly only when
     that's genuinely cleanest; otherwise wrap shared logic in a native `@Observable`.
     `Features/Player` binds the shared `PlayerViewModel` directly through `PlayerObserver`: it is the one
     model every platform renders (player spec S1), so a native copy would be a second truth. `PlayerCoordinator`
     is the engine adapter: it executes `NativePlayerEngine`'s ordered commands on AVAudioEngine and reports
     engine facts back. Kotlin types stop at `PlayerObserver` and the `Kotlin*Seam` adapters; `AudioEngine` and
     the position/segment/chapter math stay platform-neutral.

   **Multi-Apple-platform readiness (forward-looking, structure now):** iOS is the priority,
   but we will later split the native codebase to support **macOS and watchOS natively**.
   Structure everything so that split is a factoring exercise, not a rewrite: keep the shared
   Swift core free of iOS-only dependencies, isolate platform-specific code behind `#if os(...)`
   or per-platform files, and prefer organizing reusable native code so it could move into a
   Swift package/framework target consumed by `iosApp`, a future `macApp`, and `watchApp`.
   Don't build macOS/watchOS UI yet — just don't bake in assumptions that block it.
   **Apple TV is here now.** `ListenUpTV` is its own SwiftUI app. The Swift files it shares with the iPhone app are
   listed in `project.pbxproj`, under `Exceptions for "ListenUp" folder in "ListenUpTV" target`; put a file there
   instead of copying it, and keep it to what tvOS has too.
5. **The local DB is the single source of truth (non-negotiable).** iOS reads
   the shared offline-first store, never the network directly. "Build it like an iOS app"
   governs presentation — it is never license to fork a parallel native networking/cache path.
6. **Diverge in presentation, converge in contract.** If an iOS need reveals a missing
   field or use-case, change it in `sharedLogic`/contract (breaking both sides at compile
   time — the point of the shared contract). Never fork a native-only data path to dodge it.

## iOS idiom & tech

7. **iOS 26 minimum. Built with the Swift 6.4 toolchain (Xcode 27.2) in the Swift 6 language
   mode, with strict concurrency. Use the newest platform APIs the floor unlocks.**
   Concurrency conventions:
   - `ListenUp`, `ListenUpTV`, their test targets, and `ListenUpScreenshots` compile with
     `SWIFT_DEFAULT_ACTOR_ISOLATION = MainActor`: declarations default to `@MainActor`, so only
     genuine off-main boundaries (audio engine, locks, framework delegates, `@concurrent` helpers)
     carry `nonisolated`. The extensions (`ListenUpNotificationService`, `ListenUpWidgetsExtension`)
     and `ListenUpActivityKit` remain `nonisolated`.
   - No `nonisolated(unsafe)` shared mutable state. Isolate it (`@MainActor`) or guard it
     (`OSAllocatedUnfairLock`).
   - Funnel framework callbacks (KVO, time observers, notifications) through a **single
     ordered `AsyncStream`** the owning actor drains — not an unordered `Task`-per-callback
     (that reorders).
   - Any `MainActor.assumeIsolated` must document the invariant that makes it sound.
8. **Observation, not Combine.** `@Observable`/`@Bindable`; no `ObservableObject`/`@Published`
   in new code. Bridge Kotlin `Flow`/suspend → Swift `async`/`AsyncSequence` via Swift Export
   (`FlowBridge` is the established helper).
   - **Never feed Swift-Export-bridged Kotlin objects into a `ForEach`/`List`/`LazyVGrid`/`LazyVStack`.**
     Map them to a **native Swift value type at the `@Observable` observer boundary** (in `apply`)
     and feed those structs to the view. Every SwiftUI diff/layout/`scrollTo` re-reads a bridged
     object's properties across the Kotlin boundary — re-bridging per diff (`toKStringFromUtf16`)
     froze the library grid on large data. Precedents: `BookRow`, `SeriesRow`, `ContributorRow`,
     `SearchRow`, `RoleSectionRow`, `EditableRelation`. If the observer still needs the raw Kotlin
     object (e.g. for an id→object lookup on a remove/tap action), keep it as private observer
     state, off the diff path — never in the `ForEach`.
   - **Never `await` an `AppResult`-returning Kotlin suspend from Swift.** It traps in the Swift Export
     bridge (`__createProtocolWrapper(...) as! any AppResult` cast failure → frozen UI). Consume
     `AppResult` in Kotlin and expose a plain-typed `*OrNull` accessor (see `AppResult.valueOrNull` +
     the `getServerInfoOrNull`/`getRecentBooksOrEmpty`/`downloadBookOrNull`/`ensureLocalPathOrNull`
     precedents); Swift `await`s the plain optional. Enforced by `tools/scripts/check-no-appresult-await.sh`
     in the `Test (iOS)` CI job. (Plain-typed suspends — `String?`, domain types, `Flow`,
     fire-and-forget `Unit` — are fine.)
9. **Native, type-safe navigation.** `NavigationStack` + value-typed routes; sheets,
   `presentationDetents`, and inspectors over ported screens.
10. **Errors the iOS way.** The shared typed `AppError` crosses the boundary, but iOS maps
    it once at the native-VM boundary to alerts/inline state. Do not port the Compose
    `errorBus`/snackbar pattern.

## Design

11. **Liquid Glass + Apple HIG first — non-negotiable.** System materials only, never
    hand-rolled blur. The iOS `DesignSystem/` owns the look; do **not** port Compose design
    tokens. Liquid Glass + HIG always win; Android screens are inspiration only.
12. **Responsive first, adaptive where needed — accessible always. None is polish.**
    **Make layouts RESPONSIVE, not just adaptive (Apple's WWDC-2026 direction).**
    *Adaptive* = discrete branches on size class (`if .regular { 3-col grid } else { list }`):
    two hand-tuned layouts at one breakpoint. *Responsive* = the layout flows continuously with
    the **actual available width** — column counts emerge from width, spacing/margins scale, and
    it's right at **every** point on the continuum (full-screen iPad, 1/2 + 1/3 Split View,
    Stage Manager, resizable windows), not just "iPhone vs iPad." A fixed N-column grid crushes
    cards in a narrow Split View; a width-driven one stays right everywhere.
    **Build for all screen sizes as a first-class requirement** — all iPhones, all iPads,
    landscape, Split View / Stage Manager. Prefer width-driven tools: `GridItem(.adaptive(minimum:))`
    (columns flow from width), `ViewThatFits`, `containerRelativeFrame`, width-scaled sizing.
    A genuine layout-*mode* fork (row-cards ↔ grid-cards) on `horizontalSizeClass` is still fine —
    but the chosen mode's internals must be width-responsive (its grid columns flow). Treat
    size-class branches as the fallback, not the default; cover the narrow-Split-View case (where
    an iPad reports `.compact`). Apple's newest responsive APIs aren't all in stable Xcode/iOS yet —
    approach it as far as the stable tools allow now and adopt the rest as they ship. Never ship a
    blown-up iPhone UI on iPad ("a phone layout stretched on a tablet"). iOS is more constrained
    here than Android (whose shell already adapts compact/medium/expanded), which is exactly why
    iOS needs deliberate attention. The app shell is already on `.tabViewStyle(.sidebarAdaptable)`;
    Phase 2 brings the content screens up to the responsive bar one slice at a time.
    **And accessibility *is* "follows Apple guidelines":** honor Dynamic Type, VoiceOver, and the
    Liquid Glass accessibility settings — Reduce Transparency, Increase Contrast, Reduce Motion.
    **Dynamic Type — fixed-font convention:** content text (titles, labels, captions, numerals
    the user reads) uses a semantic `.font(.title3)`/`.subheadline`/`.caption`… style or
    `@ScaledMetric`, so it scales with the user's text-size setting. A literal
    `.font(.system(size:))` is allowed **only** for a decorative glyph in a fixed-size container
    (a badge circle, an SF Symbol sized to its frame) and must carry a one-line
    `// decorative fixed size` comment. A designed size between the text styles goes through
    `.scaledFont(size:weight:design:relativeTo:)` (`DesignSystem/Styles/ScaledSystemFont.swift`).
    The `fixed_font_size` SwiftLint guard fails the build on any other literal size.

## Media & process

13. **Media platform-integration completeness.** Background audio; Now Playing Info Center
    (with artwork) + `MPRemoteCommandCenter`; lock-screen controls; AirPlay;
    audio-session interruption *and* route-change handling; balanced session
    activate/deactivate. **Playback persistence lifecycle:** save position on pause, on
    seek, *and* on `scenePhase`/background/termination (guarded by `beginBackgroundTask`) —
    never rely on periodic ticks alone. App Intents/Siri/interactive widgets/Control Center
    controls where they serve audiobooks (`ListenUpActivityKit` provides the Siri and Shortcuts
    `LiveActivityIntent`s, the widgets' and Control Center's `AudioPlaybackIntent`s, and the snapshot
    `NowListeningFeed` writes to the App Group for them; no `ActivityAttributes` Lock Screen
    Live Activity is implemented yet). **CarPlay is in scope** — the entitlement
    (`com.apple.developer.carplay-audio`, type Audio) was granted 2026-08-05. Its now-playing
    screen is `CPNowPlayingTemplate.shared` rendering straight from the same
    `MPNowPlayingInfoCenter`/`MPRemoteCommandCenter` this rule already requires, so **fix car
    display bugs in `SystemIntegration`, never with a CarPlay-only patch** — the lock screen
    shares that code, and a local patch just makes the two surfaces disagree.
14. **Swift Testing (not XCTest) for native code**; shared logic keeps Kotest. Same TDD
    discipline as the root `AGENTS.md` — no fix without a failing test first, no feature
    without a test.

## Build hygiene

15. **Stale shared-framework escape hatch.** If an iOS build links *stale* shared types after
    a Kotlin edit (the Swift Export framework didn't pick up your change — new types missing,
    old shapes still linked, no compile error), run
    `rm -rf app/sharedLogic/build/{SwiftExport,SPMPackage}` from the repo root and rebuild. The
    `*GenerateSPMPackage` task is now forced to never report `UP-TO-DATE`
    (`app/sharedLogic/build.gradle.kts`), so this should no longer be necessary — keep this note
    until that wiring is confirmed on real iOS builds, then remove it.

16. **iOS local build setup.** The iOS build drives a Gradle Swift Export embed step that
    generates and compiles the `Shared`/`ListenupContract` frameworks (Swift Export is the sole
    interop layer). The build phases resolve a JDK 25 themselves, checking each candidate's
    real major version rather than trusting the lookup: an inherited `JAVA_HOME` wins (CI's
    `setup-java` supplies it), then `/usr/libexec/java_home -v 25`, then the Homebrew
    `openjdk@25` path as a last resort. So you normally need to set nothing; if none of them
    is a JDK 25 the phase fails with a named error rather than building on the wrong major —
    install a JDK 25 or point `JAVA_HOME` at one. (The version check earns its keep: the
    system resolver hands back a *newer* JDK when no 25 is registered, and the build pins 25
    in `gradle/gradle-daemon-jvm.properties`.) The first build is slow because it generates and
    compiles those Swift Export frameworks; subsequent incremental builds reuse them.
    **The pre-push gate must compile the test target** — `xcodebuild build` does *not*
    (`build-for-testing` or the full `Test (iOS)` does); see the root `AGENTS.md` "Pushing".
