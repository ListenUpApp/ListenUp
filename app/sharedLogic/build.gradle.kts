import com.calypsan.listenup.gradle.failBelowDiscoveredTestCount
import com.calypsan.listenup.gradle.forwardKotestFilterProperties
import com.calypsan.listenup.gradle.hostSqliteForAndroidTests
import com.calypsan.listenup.gradle.registerVersionConstantTask
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType

plugins {
    id("listenup.kmp.library")
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.room)
    alias(libs.plugins.mokkery)
    alias(libs.plugins.kover)
    // Must come AFTER ksp: Kotest 6 generates the Kotlin/Native test entry point through KSP, and
    // the processor is only registered if KSP is already applied. Without this plugin the Apple
    // lane compiles every commonTest spec and then runs none of them — `:server:linuxX64Test`
    // reported a green 28 tests while 54 Kotest specs sat unexecuted on its classpath, which is
    // exactly the shape of failure the discovered-test-count floor below exists to catch.
    alias(libs.plugins.kotest)
}

kotlin {
    // JVM target for desktop (Windows/Linux)
    jvm()

    // js — the web seam check (canon chapters/05-build-order.md). Compile-only: no jsTest
    // lane is wired, and the browser-bodied actuals are deliberately TODO().
    js { browser() }

    // Android target using new AGP 9.0-compatible plugin
    android {
        namespace = "com.calypsan.listenup.client.shared"

        // Enable Android unit tests (runs on JVM, connected to commonTest)
        withHostTest {}

        lint {
            checkDependencies = false // Avoid KMP dependency double-scanning
            disable +=
                setOf(
                    "InvalidPackage", // False positives on multiplatform expect/actual
                    "ObsoleteLintCustomCheck", // Third-party KMP libs may trigger this
                )
        }
    }

    // iOS and Apple TV targets. Swift Export builds its own static library, so no Objective-C framework is declared.
    iosArm64()
    iosSimulatorArm64()
    tvosArm64()
    tvosSimulatorArm64()

    applyDefaultHierarchyTemplate {
        common {
            // The cover colour rule, on every platform but Apple TV: material-color-utilities publishes no tvOS build.
            group("coverTheme") {
                withJvm()
                withJs()
                withCompilations { it.target.platformType == KotlinPlatformType.androidJvm }
                group("ios") { withIos() }
            }
            // Everywhere SQLite is compiled into the app and called on its own threads: all but the browser.
            group("bundledSqlite") {
                withJvm()
                withCompilations { it.target.platformType == KotlinPlatformType.androidJvm }
                group("apple") { withApple() }
            }
        }
    }

    // Native Swift Export — the shipping iOS interop surface. The Xcode build phase drives
    // `embedSwiftExportForXcode`, which `xcodeIntegration` registers; a post-generation patcher (further
    // down) makes the output idiomatic. `:contract` is exported in full because it is an `api` dependency
    // of commonMain. `rootPackage` requests the short package prefix; where Swift Export doesn't actually
    // collapse it, the patcher's typealias layer does.
    export {
        @OptIn(org.jetbrains.kotlin.gradle.swiftexport.ExperimentalSwiftExportDsl::class)
        swift {
            moduleName = "Shared"
            rootPackage = "com.calypsan.listenup"
            xcodeIntegration {
                // Keeps the Swift module name every `import ListenupContract` uses. 2.5.0 would call it `Contract`.
                configure(projects.contract) { moduleName = "ListenupContract" }
            }
        }
    }

    // The opt-in the Swift Export bridge needs to compile its generated Kotlin glue, which touches the
    // Beta cinterop API. Kotlin 2.5.0's glue needs no other (measured: removing it fails the iOS build;
    // removing the six it once needed alongside does not). Scoped to the iOS targets, where the glue is
    // compiled, so no other code is silently opted in.
    targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget>().configureEach {
        compilations.configureEach {
            compileTaskProvider.configure {
                compilerOptions.optIn.add("kotlinx.cinterop.BetaInteropApi")
            }
        }
    }

    sourceSets {
        // Default hierarchy template provides: commonMain -> nativeMain -> appleMain -> {iosMain, tvosMain}
        // We just get references to configure dependencies
        val appleMain = getByName("appleMain")

        commonMain.dependencies {
            // `implementation`, not `api`: Swift Export ships an `api` dependency whole, but an
            // `implementation` one only as far as Shared's public API reaches it, which keeps the Swift
            // surface to what client UI uses. Consumers that name contract types depend on it themselves.
            implementation(projects.contract)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.json)
            implementation(libs.ktor.client.logging)
            implementation(libs.ktor.client.auth)
            // The RPC transport's WebSocket plugin. Declared here so it follows the catalog's Ktor;
            // left to kotlinx-rpc it resolves to that library's older Ktor baseline on every client.
            implementation(libs.ktor.client.websockets)

            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlincrypto.sha2)
            implementation(libs.kotlinx.rpc.core)
            implementation(libs.kotlinx.rpc.krpc.client)
            implementation(libs.kotlinx.rpc.krpc.ktor.client)
            implementation(libs.kotlinx.rpc.krpc.serialization.json)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)
            implementation(libs.kotlinx.io.core)
            implementation(libs.atomicfu)
            // `implementation`, not `api`: Koin's `Module` type must not reach the public
            // export surface. A public `Module` val drags `ParametersHolder.initialize(
            // MutableList<…>)` into the Swift Export bridge and double-emits the
            // `kotlin.collections.MutableList` LLVM global, crashing the native link.
            implementation(libs.koin.core)
            implementation(libs.kotlin.logging)

            // Plain lifecycle-viewmodel, not -viewmodelCompose: commonMain uses only ViewModel and
            // viewModelScope. The -compose variant drags the Compose runtime into the logic module,
            // which is both a layering smell and the largest js-availability risk in this module.
            implementation(libs.androidx.lifecycle.viewmodel)
            implementation(libs.androidx.room.runtime)
            // The SQLite driver interfaces this module's db code speaks (SQLiteDriver,
            // SQLiteConnection, execSQL). Declared explicitly because sqlite-bundled — which
            // used to supply them transitively — is native-only and now lives in the platform
            // source sets.
            implementation(libs.androidx.sqlite)
        }

        getByName("coverThemeMain").dependencies {
            // MCU's HCT, Blend.harmonize and Celebi quantizer for the cover colour rule (Book Detail spec §2.3).
            // `implementation`, never `api`: no MaterialKolor type may reach the Swift Export surface.
            implementation(libs.materialkolor.utilities)
        }

        getByName("bundledSqliteMain").dependencies {
            // sqlite-bundled links the SQLite C amalgamation and publishes no js variant, so it
            // cannot live in commonMain. Each platform passes the driver into buildConfigured.
            implementation(libs.androidx.sqlite.bundled)
        }

        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.androidx.work.runtime.ktx)
        }

        // Apple (iOS + tvOS) shared dependencies
        appleMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }

        jsMain.dependencies {
            implementation(libs.ktor.client.js)
            // sqlite-web is the browser counterpart to sqlite-bundled: the consumer supplies
            // wasm SQLite in a Web Worker rather than receiving a compiled binary. Declared so
            // the driver seam has something real to point at; no worker is wired in this task.
            implementation(libs.androidx.sqlite.web)
        }

        jvmMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.jmdns) // mDNS server discovery
            // Note: SLF4J backend provided by consuming app (desktopApp uses logback)

            // RPC guard runtime helpers — used by rpc-guard-ksp generated code.
            // These live in jvmMain so KSP-generated *Guarded classes (also jvmMain)
            // can compile against them. The desktop client carries them on its
            // classpath but never calls them.
            implementation(libs.kotlinx.coroutines.slf4j)
        }

        jvmTest.dependencies {
            // logback-classic instead of slf4j-simple: the rpcguard helpers use MDC
            // (via kotlinx-coroutines-slf4j) which requires a backend that supports
            // Mapped Diagnostic Context. slf4j-simple always returns null for MDC.get().
            implementation(libs.logback.classic)
            implementation(libs.androidx.room.testing) // MigrationTestHelper for W4.5+
            implementation(libs.kotest.runner.junit5) // JVM-only runner; engine + assertions inherited from commonTest
            // G1: Konsist — architectural assertions on the contract boundary.
            // Rules scan the entire repo from a single test source set on JVM.
            implementation(libs.konsist)
            // Tier 3 e2e fixture wires `:shared`'s client engine against the real
            // `:server` testApplication in-process. Test-classpath only — production
            // jvmMain has no server dep.
            implementation(project(":server"))
            // Ktor server is an `implementation` dep of `:server`, so consuming server symbols
            // from `:shared:jvmTest` requires it on the test classpath explicitly. Confined to
            // jvmTest — production is unaffected.
            implementation(libs.ktor.server.core)
            implementation(libs.ktor.server.cio)
            implementation(libs.ktor.server.test.host)
            implementation(libs.ktor.server.content.negotiation)
            implementation(libs.ktor.server.auth)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.koin.ktor)
            // kotlinx-rpc ktor-server DSL — the Tier 3 e2e harness mounts the
            // `BookService` RPC route alongside `syncRoutes()` so client→server
            // BookService calls round-trip in-process. Test-classpath only.
            implementation(libs.kotlinx.rpc.krpc.ktor.server)
        }

        commonTest.dependencies {
            implementation(libs.mokkery.runtime)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.koin.test)
            implementation(libs.turbine)
            implementation(libs.ktor.client.mock)
            implementation(libs.kotest.framework.engine)
            implementation(libs.kotest.assertions.core)
            // Property tests: ExternalRatingTest and the image-framing maths (core/image).
            implementation(libs.kotest.property)
        }
    }
}

// "Did this lane actually run?" guards, not coverage targets (canon-alignment plan A3) — a collapsed
// classpath (a source set silently dropped from the compilation, a broken dependency) still reports
// BUILD SUCCESSFUL with zero failures, which is worse than a run that fails outright. A finalizer counts
// each lane's JUnit XML after the run (build-logic's TestDiscoveryFloor.kt), so it reads the TASK TOTAL
// across forked workers and still fires when a lane found nothing at all.
//
// Each catches COLLAPSE, not attrition: the counts that ran green are noted beside each floor, and every
// bar sits well below, so an honest deletion never trips it. A floor hugging the current count is a
// ratchet, and a ratchet just teaches people to edit the number without reading it.
// A lane with a lane-only source set must sit above the common set's count, and anchors vouch for that
// source set by name: jvmTest is the common tests plus the JVM-only Konsist rules and Koin verify specs,
// so a floor under the common count would pass with all of them gone.
// 4,735 ran green on 2026-10-09.
failBelowDiscoveredTestCount(
    "jvmTest",
    floor = 3700,
    anchorSpecs =
        listOf(
            "com.calypsan.listenup.konsist.KonsistScopeTest",
            "com.calypsan.listenup.client.di.AppCoreModuleVerifyTest",
        ),
)
// 4,039 ran green on 2026-10-31, 43 of them in androidHostTest alone (the other 3,996 are common). 90 % of
// the total is under the common count, so the floor is common + 1 rounded up: a lane that lost its
// lane-only source set — the only `verify()` of the player's DI modules — would count 3,996 and fail.
failBelowDiscoveredTestCount(
    "testAndroidHostTest",
    floor = 4000,
    anchorSpecs = listOf("com.calypsan.listenup.client.di.KoinModuleVerifyTest"),
)
// The Apple lane needs one more than most: a native lane missing its Kotest entry point reports green
// over zero discovered specs, which is indistinguishable from a healthy run. 4,053 ran green on
// 2026-10-31, 57 of them in appleTest (the only source set that compiles appleMain); the other 3,996 are
// common, and 90 % of the total is under that, so the floor is common + 1 rounded up. Native XML prefixes
// every `classname` with the lane name, and the helper accepts that single lane segment before the anchor.
failBelowDiscoveredTestCount(
    "iosSimulatorArm64Test",
    floor = 4000,
    anchorSpecs = listOf("com.calypsan.listenup.client.download.AppleDownloadPathsTest"),
)

// Kotest uses JUnit 5 as its runner on JVM
tasks.named<Test>("jvmTest") {
    useJUnitPlatform()
    // Gradle's default Test heap (512m) is too small for this suite and OOMs. Two things need
    // headroom: the in-process Ktor servers (Room + RPC e2e tests) in a single non-forked
    // worker, and the Konsist architectural rules, which hold a single shared PSI scope of the whole
    // production tree (~1.5k files) for the lifetime of the run (see konsist/KonsistScope.kt).
    maxHeapSize = "4g"
    // Forward Kotest's native filter properties into the forked test JVM — see CLAUDE.md's
    // "Running a single test" section for the supported single-spec commands per lane.
    forwardKotestFilterProperties()
    // ⛔ Konsist reads the whole production tree off the filesystem at RUN time, through JVM file
    // APIs Gradle cannot see. Nothing here depends on `:app:webApp` or `:server`, so without this
    // a commit touching only those modules leaves this task UP-TO-DATE and every architectural
    // rule silently re-reports its previous verdict — including on CI, via the build cache.
    //
    // Found by sabotage: deleting a wired callback from a `:app:webApp` session failed nothing
    // until `--rerun-tasks`, and `WebSessionCoversItsViewModelRule` exists precisely to catch that.
    //
    // Derived from Gradle's own module list rather than a hand-kept copy, so a new module is
    // covered the day it is added. `tools/build-logic` is a separate included build and is out of
    // Konsist's scope for the same reason it is out of `EXPECTED_MODULE_DIRS`.
    inputs
        .files(
            rootProject.allprojects
                .map { it.projectDir.resolve("src") }
                .filter { it.isDirectory }
                .map { fileTree(it) { include("**/*.kt") } },
        ).withPropertyName("konsistProductionSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // NoRestSurfaceRegrowthRule compares this with the server's routes.
    inputs
        .file(rootProject.file("contract/src/jvmTest/resources/what-clients-send.txt"))
        .withPropertyName("whatClientsSend")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // Pin the E2E retry ledger (written by HeavyweightE2ERetryExtension) to an absolute path under
    // this module's build/, so its location is workingDir-independent and identical in shape to the
    // server's — CI reads app/sharedLogic/build/e2e-retries.log.
    val e2eRetryLedger =
        layout.buildDirectory
            .file("e2e-retries.log")
            .get()
            .asFile
    systemProperty("listenup.e2eRetryLedger", e2eRetryLedger.absolutePath)
    // Truncate the ledger ONCE per task run so the retry extension is purely append-only — identical
    // model to :server:jvmTest (which forks workers every 25 classes and must not truncate per-worker).
    // This module runs a single non-forked worker, but keeping both on the same append-only contract
    // means the extension code is byte-identical and can't drift.
    doFirst {
        e2eRetryLedger.delete()
    }
}

// androidHostTest compiles commonTest sources but is not part of the jvmTest source set tree, so
// it needs the JUnit 5 runner declared directly on the generated configuration — that mirrors
// jvmTest so Kotest FunSpec specs execute identically on both host-test surfaces. Konsist is NOT
// here: the architectural rules live in jvmTest now (they read the filesystem through JVM APIs and
// cannot compile for a native target), so they run once rather than on both host surfaces.
dependencies {
    "androidHostTestImplementation"(libs.kotest.runner.junit5)
    // The download transports' tests: a WorkManager worker through work-testing, and the Android 14+ job's shape on
    // Robolectric's framework (JobInfo, NetworkRequest). JUnit 4 under Robolectric, so the vintage engine runs them.
    "androidHostTestImplementation"(libs.robolectric)
    "androidHostTestImplementation"(libs.androidx.work.testing)
    "androidHostTestImplementation"(libs.kotlinx.coroutines.test)
    // JUnit 4 and ApplicationProvider for the Robolectric runner; a settable future for WorkManager's foreground seam.
    "androidHostTestImplementation"(libs.androidx.test.ext.junit)
    "androidHostTestImplementation"(libs.concurrent.futures)
    "androidHostTestRuntimeOnly"(libs.junit.vintage.engine)
}

// The Apple lane: `iosSimulatorArm64Test` runs this module's commonTest specs on a simulator, so
// shared presentation/data logic and the `appleTest` specs for `appleMain` are covered by the same
// run. Kotlin/Native, not JVM — hence a `KotlinNativeTest` rather than a `Test` task.
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest>().configureEach {
    // The native mirror of jvmTest's `java.io.tmpdir` redirect. The Kotlin/Native runner inherits
    // the ambient environment, and kotlinx.io resolves `SystemTemporaryDirectory` as
    // `getenv("TMPDIR") ?: getenv("TMP") ?: ""` — with neither set it hands back the EMPTY path and
    // every temp-file fixture dies with `mkdir failed: No such file or directory`. Pointing TMPDIR
    // under build/ makes commonTest specs behave identically on both lanes and keeps the artefacts
    // inside `clean`'s reach. Same treatment as `:server`'s native lane.
    val nativeTestTmpDir =
        layout.buildDirectory
            .dir("native-test-tmp/$name")
            .get()
            .asFile
    environment("TMPDIR", nativeTestTmpDir.absolutePath)
    doFirst {
        nativeTestTmpDir.deleteRecursively()
        nativeTestTmpDir.mkdirs()
    }
}

// Room asks Android whether the device is short of memory, so that has a test on Robolectric, with a real database.
hostSqliteForAndroidTests(libs.androidx.sqlite.bundled.jvm)

tasks.matching { it.name == "testAndroidHostTest" }.configureEach {
    if (this is Test) {
        useJUnitPlatform()
        // The 512m default OOMs on this surface's in-process Room + Ktor fixtures. It no longer
        // carries the Konsist PSI scope (those rules moved to jvmTest), but the fixtures alone
        // still need the headroom.
        maxHeapSize = "4g"
        forwardKotestFilterProperties()
    }
}

// Define Room Schema location (optional but good practice)
room3 {
    schemaDirectory("$projectDir/schemas")
}

// NOTE: stately-concurrent-collections (pulled transitively by koin-core) ships a
// ConcurrentMutableList/Map that Koin uses at runtime on Kotlin/Native — `KoinPlatformTools.
// safeHashMap()` constructs `ConcurrentMutableMap` during `startKoin`, so it MUST be on the
// classpath or the app aborts at launch with an IrLinkageError. It must NOT be excluded.
// The Swift Export `MutableList` link collision it once caused is prevented structurally
// instead: the DI `Module` vals are `internal`, so koin-core never reaches the exported Swift
// surface and its mutable-collection bridge is never generated.

// ---- Swift Export idiom passes ---------------------------------------------------------------
// Kotlin 2.5.0's Swift Export compiles as generated but isn't idiomatic Swift: types stay nested,
// sealed subtypes keep mangled names, enum cases keep SCREAMING_SNAKE. The three regex-based passes
// that fix that (`camelCase`, `flatTypealias`, `sealedAlias`) live in `build-logic`'s
// `SwiftExportSourcePatcher` — pure `String -> String` cores (unit-tested
// by `SwiftExportSourcePatcherTest` on the Linux `Test (JVM)` lane: `./gradlew
// :build-logic:convention:test`) plus a thin file-walking `patchPackage` wrapper. See that
// object's KDoc for what each transform stands in for and what retires it.
//
// Patch the generated SPM package sources after generation, before `BuildSPMPackage` compiles
// them (it dependsOn `GenerateSPMPackage`). Idempotent — re-running on already-patched output is
// a no-op, so it composes with Gradle's up-to-date checks.
tasks.matching { it.name.endsWith("GenerateSPMPackage") }.configureEach {
    // Never report UP-TO-DATE. KGP doesn't declare commonMain / `:contract` Kotlin sources as
    // inputs of SPM generation, so after a shared-code edit Gradle can skip this task — leaving
    // Xcode to link a STALE framework (old types, no compile error). The only prior workaround was
    // an undocumented `rm -rf app/sharedLogic/build/{SwiftExport,SPMPackage}`. The post-gen patcher
    // `doLast` below is idempotent (re-running on already-patched output is a no-op), so always
    // regenerating composes cleanly. Mirrors the always-verify gate in
    // `listenup.localization.gradle.kts`.
    outputs.upToDateWhen { false }
    // Patch only THIS task's own per-target SPM package, not the shared `build/SPMPackage` parent.
    // That dir holds one subdir per iOS target+config (`iosArm64/Debug`, `iosSimulatorArm64/Debug`, …),
    // and `patchPackage` selects a single `Shared.swift` via `firstOrNull`. Pointing it at the parent
    // lets an already-patched sibling target — whose sealed-alias marker makes
    // `appendSealedSubtypeAliases` return 0 — trip the `count > 0` floor below. That's the
    // intermittent "matched 0 sealed types" failure seen when a device build runs while a simulator
    // package is already patched (or vice versa). Scoping to this task's own `<target>/<config>` dir
    // isolates the per-target patches.
    val packageStem = name.removeSuffix("GenerateSPMPackage") // e.g. "iosArm64Debug"
    val configName =
        listOf("Debug", "Release").firstOrNull(packageStem::endsWith)
            ?: error("Unexpected GenerateSPMPackage task name '$name' — cannot derive its SPM config dir.")
    val targetName = packageStem.removeSuffix(configName) // e.g. "iosArm64"
    val spmPackageDir = project.layout.buildDirectory.dir("SPMPackage/$targetName/$configName")
    doLast {
        val counts =
            com.calypsan.listenup.gradle.SwiftExportSourcePatcher
                .patchPackage(spmPackageDir.get().asFile)
        // Fail-fast on a silent codegen-shape drift. A Kotlin/Swift-Export bump that breaks the
        // sealed-subtype or flat-typealias regexes would otherwise ship a bridge with no subtype
        // aliases / no flat aliases on a green Linux PR. `camelCase` can legitimately match nothing,
        // so it is not floored here.
        check((counts["sealedAlias"] ?: 0) > 0) {
            "Swift Export patcher: appendSealedSubtypeAliases matched 0 sealed types — the generated output " +
                "shape likely changed (Kotlin/Swift-Export bump). The bridge would ship with no subtype " +
                "aliases. Run `./gradlew :build-logic:convention:test` to localize the broken transform."
        }
        check((counts["flatTypealias"] ?: 0) > 0) {
            "Swift Export patcher: 0 flat typealiases emitted — generated shape drift. Run " +
                "`./gradlew :build-logic:convention:test` to localize the broken transform."
        }
        logger.lifecycle("Swift export patcher: $counts")
    }
}

// Kotlin-side twin of the SPM patch above, for the generated `swiftExportMain` glue. Swift Export
// emits a reverse bridge (Swift overriding a Kotlin member) per open member, bound by bare method
// NAME. On an overloaded name the Kotlin/Native binder resolves an arbitrary overload — for
// `ViewModel.addCloseable` the final two-argument one — and the link dies in codegen with
// `is not found in vtable`. The only seam is between generation and `compileSwiftExportMain`,
// which is this task's `doLast`; no Swift references the dropped pair.
// Only the per-target generators (`iosArm64SwiftExport`, `tvosSimulatorArm64SwiftExport`, …);
// KGP also registers `check…ForEmbedSwiftExport`, which shares the suffix and has no glue dir.
val swiftExportGenerator = Regex("""^((?:ios|tvos)\w+?)SwiftExport$""")
tasks.matching { swiftExportGenerator.matches(it.name) }.configureEach {
    val (targetName) = swiftExportGenerator.matchEntire(name)!!.destructured
    val glueDir = project.layout.buildDirectory.dir("SwiftExport/$targetName/files")
    doLast {
        val dropped =
            com.calypsan.listenup.gradle.SwiftExportGluePatcher
                .patchGlue(glueDir.get().asFile)
        // Kotlin 2.5.0 still emits the overloaded `ViewModel.addCloseable` reverse bridge. If a release stops
        // emitting it, this fails so the patcher can be retired rather than linger as dead code.
        check(dropped > 0) {
            "Swift Export glue patcher dropped no reverse bridges. If Swift Export no longer emits ambiguous ones, " +
                "delete SwiftExportGluePatcher and this wiring."
        }
        logger.lifecycle("Swift export glue patcher: dropped $dropped ambiguous reverse bridge(s)")
    }
}

// The glue patch above hangs off generator tasks found by name. 2.5.0 renamed them and the patch stopped
// running without a sound; this makes a future rename fail the build instead.
gradle.taskGraph.whenReady {
    val packaging =
        allTasks.any {
            it.project == project && (it.name == "embedSwiftExportForXcode" || it.name.endsWith("GenerateSPMPackage"))
        }
    val generators = allTasks.count { it.project == project && swiftExportGenerator.matches(it.name) }
    check(!packaging || generators > 0) {
        "Swift Export glue patcher matched no generator task in this build: the task names changed. Update `swiftExportGenerator`."
    }
}

// Wire KSP for Room - platform-specific targets only
// Note: kspCommonMainMetadata is intentionally omitted to avoid generating
// an actual object that conflicts with the expect declaration.
// Platform-specific KSP tasks generate the actual implementations.
//
// rpc-guard-ksp runs on kspJvm only: it discovers @Rpc interfaces in commonMain
// and emits *Guarded decorator classes + RpcGuardDispatcher into the JVM source
// set. These generated classes compile against the rpcguard runtime helpers in
// jvmMain (withMdc, currentCorrelationId) and are consumed by
// :server transitively via the shared JVM artifact.
dependencies {
    // Android target
    add("kspAndroid", libs.androidx.room.compiler)

    // iOS targets
    add("kspIosArm64", libs.androidx.room.compiler)
    add("kspIosSimulatorArm64", libs.androidx.room.compiler)

    // Apple TV targets
    add("kspTvosArm64", libs.androidx.room.compiler)
    add("kspTvosSimulatorArm64", libs.androidx.room.compiler)

    // JVM target (desktop)
    add("kspJvm", libs.androidx.room.compiler)

    // JS target (web seam check) — Room generates the ListenUpDatabaseConstructor js actual.
    // Required: KSP is registered per-target here, so without this the expect has no actual and
    // no hand-written file can legally supply one.
    add("kspJs", libs.androidx.room.compiler)
}

// ---- Swift Export worker classpath: IntellijCoroutines fix --------------------------------
// `embedSwiftExportForXcode` runs the Kotlin Analysis API in a Gradle worker whose classpath is
// resolved by the `swiftExportClasspathResolvable` configuration. That worker requires
// `kotlinx.coroutines.internal.intellij.IntellijCoroutines`, which ships ONLY in the JetBrains
// "intellij deps" coroutines variant — NOT in standard kotlinx-coroutines. The worker otherwise
// resolves standard `kotlinx-coroutines-core-jvm` (1.8.0, pulled transitively by the Analysis API),
// so a COLD Swift-export build crashes with `NoClassDefFoundError: …/IntellijCoroutines` (warm
// Konan/worker caches hide it — which is why the iOS lane looked green until a cache-miss rebuild).
// Redirect coroutines-core to the intellij variant on THIS worker configuration only; the app's own
// coroutines (and every other configuration) are untouched.
configurations.matching { it.name == "swiftExportClasspathResolvable" }.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlinx" &&
            (requested.name == "kotlinx-coroutines-core" || requested.name == "kotlinx-coroutines-core-jvm")
        ) {
            useTarget("org.jetbrains.intellij.deps.kotlinx:kotlinx-coroutines-core-jvm:1.11.0-intellij-1")
            because(
                "Swift Export's Analysis API worker needs IntellijCoroutines (only in the intellij coroutines variant)",
            )
        }
    }
}

// ── Injected client version ─────────────────────────────────────────────────
// Generates ClientVersion.kt from the repo-root VERSION file at build time so
// DefaultClientIdentity announces the true marketing version (single source of
// truth shared with the server — see server/build.gradle.kts's mirror-image
// generateServerVersion task), rather than a hardcoded constant that silently
// goes stale.
val generateClientVersion =
    registerVersionConstantTask(
        taskName = "generateClientVersion",
        packageName = "com.calypsan.listenup.client.domain.version",
        fileName = "ClientVersion.kt",
        constantName = "CLIENT_VERSION",
    )

kotlin.sourceSets.commonMain
    .get()
    .kotlin
    .srcDir(generateClientVersion)

// sharedLogic carries many KMP targets (jvm, android, iosArm64, iosSimulatorArm64, plus
// metadata compiles) — match every `compile*Kotlin*` task rather than enumerate them, so future
// targets pick up the dependency automatically. This also covers the Apple compile tasks without
// ever invoking them: Gradle only wires the dependency edge at configuration time, and those tasks
// simply aren't in the task graph on a Linux build. KSP tasks (Room's processor) also read
// commonMain sources and need the same edge — but their names are inconsistent (`kspKotlinJvm`
// contains "Kotlin", `kspAndroidMain` does not), so match ALL `ksp*` tasks, not just Kotlin-named
// ones. Gradle's implicit-dependency validation fails the build if any consumer is omitted.
tasks
    .matching {
        (it.name.startsWith("compile") && it.name.contains("Kotlin")) || it.name.startsWith("ksp")
    }.configureEach { dependsOn(generateClientVersion) }
