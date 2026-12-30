<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset=".github/logo-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset=".github/logo-light.svg" />
    <img src=".github/logo-light.svg" alt="ListenUp" width="120" />
  </picture>
</p>

<p align="center">
  <strong>A modern, offline-first audiobook player for Android, iOS, the TV &amp; the browser</strong>
</p>

<p align="center">
  <a href="https://kotlinlang.org/docs/multiplatform.html"><img src="https://img.shields.io/badge/Kotlin-Multiplatform-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin Multiplatform" /></a>
  <a href="https://developer.android.com"><img src="https://img.shields.io/badge/Android-11%2B-3DDC84?logo=android&logoColor=white" alt="Android" /></a>
  <a href="https://developer.apple.com/ios/"><img src="https://img.shields.io/badge/iOS-26%2B-000000?logo=apple&logoColor=white" alt="iOS" /></a>
  <a href="https://www.jetbrains.com/compose-multiplatform/"><img src="https://img.shields.io/badge/Compose-Multiplatform-4285F4?logo=jetpackcompose&logoColor=white" alt="Compose Multiplatform" /></a>
  <!-- Rewritten automatically by the Release workflow's version-bump step. Do not hand-edit. -->
  <img src="https://img.shields.io/badge/status-beta%20v0.9.22-orange" alt="Beta v0.9.22" />
  <img src="https://img.shields.io/badge/License-AGPL--3.0-blue" alt="License" />
</p>

<img src=".github/screenshots/listenup-hero-banner.webp" alt="Hero Banner">

<p align="center">
  ListenUp is a <strong>self-hosted audiobook platform</strong>: native apps for Android, iOS, Android TV and Apple TV, plus a web client your server hosts itself, backed by a
  ListenUp server that you run yourself — included right here in this repository. Built with
  <a href="https://kotlinlang.org/docs/multiplatform.html">Kotlin Multiplatform</a> and designed
  <strong>offline-first</strong> — download your books, sync your progress in real time, and pick up
  where you left off on any device.
</p>


---

## Why ListenUp

- **Truly yours** — self-hosted from the ground up. Your library, your server, your data. No accounts on someone else's cloud.
- **Offline-first** — download once, listen anywhere. The app works with or without a connection, and it never strands you with stale state.
- **Always in sync** — pick up exactly where you left off on any device, in real time.
- **Made for sharing** — activity feeds and leaderboards turn solitary listening into something you share with the people you read alongside.
- **Native & beautiful** — Compose Multiplatform on Android and Android TV, SwiftUI on iOS and Apple TV, for a fast, modern feel on every device.

## Features

- 🎧 **Audiobook playback** — chapter navigation, sleep timer, variable speed, resume anywhere
- 🚗 **In the car** — Android Auto and Apple CarPlay: pick up where you left off, browse your library, and hop between chapters from the dash
- 📺 **On the TV** — apps for Android TV and Apple TV made for a remote and a sofa: sign in by scanning a code, a profile with a PIN for each person, and a dark resting screen that protects OLED TVs
- 📥 **Offline First** — books and library content are downloaded for offline playback
- 🔄 **Real-time sync** — progress syncs across your devices instantly over a live connection to your server
- 📚 **Rich library** — browse by collection, contributor, series, or tag
- 📖 **Shelves** — organize your library with your own custom shelves
- 📄 **In-app reading** — built-in reader for PDF & ebook supplements that ship with a title
- 🔍 **Discover** — search and browse your server's catalog, with a local fallback when you're offline
- 👥 **Social** — activity feed and listening leaderboard
- 🛠️ **Admin tools** — manage collections, categories, the import inbox, and backups from the app
- 🎨 **Modern design** — Material 3 Expressive with dynamic color on Android, native SwiftUI and Liquid Glass on iOS

## Platforms
<img src=".github/screenshots/listenup-book-detail.webp" alt="Book Detail">
Beta ships on the platforms below; more are on the way.

| Platform | Status | Audio Engine |
|----------|--------|-------------|
| Android  | ✅ Beta | Media3 / ExoPlayer |
| iOS      | ✅ Beta | AVFoundation |
| Web      | ✅ Beta | hls.js + Web Audio (served by your own server) |
| Android TV | ✅ Beta | Media3 / ExoPlayer (streams from your server) |
| Apple TV | ✅ Beta | AVFoundation (streams from your server) |
| Android Auto | ✅ Beta | Media3 / ExoPlayer (via the Android app) |
| Apple CarPlay | ✅ Beta | AVFoundation (via the iOS app) |

**What the web client does and doesn't do.** It is the same library, player, editing and admin
surface as the apps, running in a browser with no install and nothing to sign up for — your server
serves it. Two honest limits: there are **no offline downloads** (a browser cannot hold your
library the way the apps do, so playback needs the server reachable), and **notifications reach
your phone, not the tab**. Books in formats a browser cannot decode are transcoded on the fly by
the server, so they play.

**What the TV apps do and don't do.** They are for listening: your library, search, shelves, series and the player, all with the remote. They stream from your server, so there are **no offline downloads**, and editing, uploads and admin stay in the phone apps and the web client.

**In development (not currently shipping):** Desktop (JVM and native macOS) builds from this codebase, but the shipping focus is iOS, Android, the TV and the web — desktop will be shored up and rebuilt later. Other platforms to follow.

## Getting the Beta

- **iOS** — [Join the TestFlight beta](https://testflight.apple.com/join/5DJ6GZdt)
- **Android** — [Get it on Google Play](https://play.google.com/store/apps/details?id=com.calypsan.listenup.client)
- **Android TV** (Android 11+, Google TV included) — the same [Google Play](https://play.google.com/store/apps/details?id=com.calypsan.listenup.client) app, installed on the TV
- **Apple TV** (tvOS 26+) — join the [TestFlight beta](https://testflight.apple.com/join/5DJ6GZdt) on your iPhone or iPad, then install ListenUp from the TestFlight app on the TV
- **Web** — nothing to join. [Run a server](#run-your-own-server) and open it in a browser; the web client is served at `/`.

### Connecting to a Server

ListenUp is a client-server app — you connect the app to your own [ListenUp server](#run-your-own-server).

1. Launch the app.
2. On the connect screen, enter your server address (e.g. `http://192.168.1.100:8080`), or let the app discover servers on your local network automatically via mDNS.
3. Sign in, or accept an invite link.

## Run Your Own Server

The ListenUp server lives in this repository as the `:server` module — there's no separate download. To run it from source:

```bash
./gradlew :server:runJvm
```

It serves on port `8080` by default. Point the app at `http://<your-host>:8080` (or rely on mDNS on the same network) and sign in — **or just open that URL in a browser**, which is the web client.

The server image ships the web client and serves it at `/` with no configuration. If you would rather it served nothing there, start the container with an empty `LISTENUP_WEB_ROOT` (`-e LISTENUP_WEB_ROOT=`). See the docs site for [installation (Docker)](https://listenup.audio/getting-started/installation/), [configuration](https://listenup.audio/server/configuration/), [backups](https://listenup.audio/server/backups/), and [reverse proxy / HTTPS](https://listenup.audio/server/reverse-proxy/).

### Demo server

Want to try ListenUp without pointing it at a real collection? The build can generate a small synthetic audiobook library and boot a seeded demo server against it (requires `ffmpeg`):

```bash
./gradlew :server:runDemo
```

## Building From Source

For contributors who want to build the apps and server locally.

### Prerequisites

- **JDK 25** (the build pins it as `jdk` in `gradle/libs.versions.toml`; Gradle auto-provisions a matching JDK via the Foojay toolchain resolver if you don't have one)
- **Android SDK** with API 33+ (for Android builds) — Android Studio Otter or later recommended
- **Xcode 27** (for iOS builds, macOS only)
- **Native link headers** (only for the server's Linux-native lane, `./gradlew :server:linuxX64Test`): Debian/Ubuntu `libargon2-dev libsqlite3-dev libcurl4-openssl-dev`; Arch `argon2 sqlite curl`. Not needed for the JVM server or the Android app.
- **Node 24+, pnpm and Playwright Chromium** (only for the web client's tests and production bundle — see [Web client](#web-client) below)

### Build & Run

```bash
# Clone
git clone https://github.com/ListenUpApp/ListenUp.git
cd ListenUp

# Android (debug APK)
./gradlew :app:androidApp:assembleDebug

# Server
./gradlew :server:runJvm
```

For iOS, open `app/iosApp/ListenUp.xcodeproj` in Xcode and run the `ListenUp` scheme against a simulator or device. The Apple TV app is the `ListenUpTV` scheme in the same project.

### Web client

The web client lives in `app/webApp`: Kotlin compiled to JavaScript, with a Vite + Playwright toolchain under `app/webApp/web`. Its tests run in a real browser, so they need:

- **Node 24 or newer** (`engines.node` in `app/webApp/web/package.json`)
- **pnpm**, at the version pinned by `packageManager` in the same file
- **Playwright's Chromium**

```bash
# One-time toolchain setup
cd app/webApp/web
pnpm install --frozen-lockfile
pnpm exec playwright install chromium
cd ../../..

# Browser tests
./gradlew :app:webApp:webKotest

# Production bundle (the one the server image ships)
./gradlew :app:webApp:webBundle
```

Before pushing, run the full checklist in the ["Pushing" section of `AGENTS.md`](AGENTS.md#pushing).

## Architecture

```
ListenUp/
├── contract/      # Client↔server contract: @Rpc service interfaces, @Serializable DTOs, error hierarchy
├── app/
│   ├── sharedLogic/   # KMP shared core — domain models, repositories, sync engine, DI, ViewModels (no UI)
│   ├── sharedUI/      # Compose Multiplatform UI (Android and Android TV), organized by feature
│   ├── androidApp/    # Android application entry point
│   ├── iosApp/        # iOS and Apple TV apps — SwiftUI shells over the shared Kotlin core
│   └── webApp/        # Web client — Compose HTML (Kotlin/JS) over the shared Kotlin core, served by the server
├── server/        # Self-hostable Ktor server — the hub every client (Android, iOS, TV and web) connects to
└── tools/
    ├── build-logic/   # Gradle convention plugins + custom Detekt rules
    └── rpc-guard-ksp/ # KSP processor guarding the RPC boundary
```

ListenUp follows **MVVM** with offline-first data flow and a clean separation between layers:

- **`contract`** is the single source of truth for the client↔server boundary — shared by both sides so a field rename breaks at compile time, not in production.
- **`app/sharedLogic`** holds all business logic, data access, the sync engine, and ViewModels (shared across Android, iOS and web). The local database is the single source of truth; the UI reads from it, never from the network directly.
- **`app/sharedUI`** holds the Compose Multiplatform screens, organized by feature.
- **`app/androidApp`** is the thin Android entry point that wires up platform-specific services and launches the shared Compose experience; **`app/iosApp`** (SwiftUI) and **`app/webApp`** (Compose HTML) build their own UI over the same shared core.

## Tech Stack

| Layer | Technology                                                                                    |
|-------|-----------------------------------------------------------------------------------------------|
| Language | [Kotlin 2.5](https://kotlinlang.org/) (Multiplatform)                                         |
| UI | [Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/), Material 3, Navigation 3 |
| DI | [Koin](https://insert-koin.io/)                                                               |
| Networking | [Ktor](https://ktor.io/) + [kotlinx.rpc](https://github.com/Kotlin/kotlinx-rpc)               |
| Client persistence | [Room](https://developer.android.com/training/data-storage/room) (Multiplatform)              |
| Server persistence | [SQLDelight](https://cashapp.github.io/sqldelight/) + SQLite                                  |
| Image loading | [Coil](https://coil-kt.github.io/coil/)                                                       |
| Playback (Android) | [Media3 / ExoPlayer](https://developer.android.com/media/media3)                              |
| Playback (iOS, Apple TV) | AVFoundation                                                                                  |
| Serialization | [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization)                      |
| Code quality | Detekt, ktlint                                                                                |

## License

ListenUp is licensed under the **AGPL-3.0**. See [LICENSE](LICENSE) for the full text.
