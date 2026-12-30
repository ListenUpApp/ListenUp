import com.calypsan.listenup.gradle.failBelowDiscoveredTestCount
import com.calypsan.listenup.gradle.forwardKotestFilterProperties
import org.gradle.kotlin.dsl.support.serviceOf

plugins {
    id("listenup.kmp.library")
    id("listenup.localization")
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.mokkery)
    alias(libs.plugins.aboutlibraries)
    alias(libs.plugins.kover)
    alias(libs.plugins.ksp)
}

// Mokkery is used in androidHostTest (BrowseTreeProviderTest).
//
// Both flags below are module-wide and therefore apply to every future mokkery
// mock in androidHostTest; revisit them when a test surfaces a different
// mockability need.
//
// - `ignoreFinalMembers` lets us mock open/final members without marking each
//   member `open` individually.
// - `stubs.allowConcreteClassInstantiation` lets mokkery synthesize stub
//   instances for concrete constructor argument types (DeviceContext,
//   EndPlaybackSessionHandler).
mokkery {
    ignoreFinalMembers.set(true)
    stubs.allowConcreteClassInstantiation.set(true)
}

composeCompiler {
    metricsDestination = layout.buildDirectory.dir("compose-metrics")
    reportsDestination = layout.buildDirectory.dir("compose-reports")
    // Domain models and wire types from modules the Compose compiler does not process; see the
    // file for what may be listed and why.
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose-stability.conf"))
}

compose.resources {
    // Pin the generated Res package so it stays independent of the module
    // directory name (the renamed :app:sharedUI module would otherwise shift it
    // to listenup.sharedui.generated.resources and break every import).
    packageOfResClass = "listenup.composeapp.generated.resources"
}

// exportLibraryDefinitions is NOT in the assemble/compile task graph — it only runs when
// explicitly invoked: ./gradlew :app:sharedUI:exportLibraryDefinitions
// Because regeneration is always a deliberate manual step, offlineMode = false is safe
// for CI: the export task simply never executes during a normal build.
// The collect task that DOES run during normal builds fetches nothing because
// fetchRemoteLicense = false and fetchRemoteFunding = false — so offlineMode = false has
// two independent guards and must not be "fixed" back to true.
aboutLibraries {
    offlineMode = false

    collect {
        // Disable GitHub API calls — no token required, no rate-limit risk.
        // Standard SPDX license texts are fetched from the SPDX data set without
        // needing a GitHub token; only per-repo licence discovery needs the API.
        fetchRemoteLicense = false
        fetchRemoteFunding = false
    }

    library {
        // Compose Desktop and Skiko ship one native runtime per host (`…-linux-x64`, `…-macos-arm64`),
        // and the build resolves the one for the machine it runs on. Listed, they would make the
        // manifest differ by machine. Both carry the licence of the Compose libraries already listed.
        exclusionPatterns.addAll(
            Regex("""org\.jetbrains\.compose\.desktop:desktop-jvm-.+""").toPattern(),
            Regex("""org\.jetbrains\.skiko:skiko-awt-runtime-.+""").toPattern(),
        )
    }

    export {
        // Write the generated JSON directly into Compose resources so it is
        // bundled at compile time and accessible via Res.readBytes().
        outputFile = file("src/commonMain/composeResources/files/aboutlibraries.json")
        prettyPrint = true
    }
}

// ── OSS license-manifest drift gate ─────────────────────────────────────────
// `verifyLicenses` mirrors `verifyStrings`: regenerate, diff against the
// committed artifact, fail with a "commit the result" message on drift.
// Mechanics differ because the license data comes from the plugin's
// dependency-graph collector (not a pure function): the committed manifest is
// snapshotted BEFORE exportLibraryDefinitions rewrites it in place, then the
// gate diffs snapshot vs regenerated. On drift the corrected file is already
// on disk — review and commit it. (Export output is deterministic on any machine:
// entries are sorted, the timestamp metadata block is disabled by default, and
// the host-specific desktop runtimes are excluded above.)
val licenseManifestFile = file("src/commonMain/composeResources/files/aboutlibraries.json")
val licenseManifestSnapshot = layout.buildDirectory.file("aboutLibraries/committed-manifest-snapshot.json")

val snapshotLicenseManifest =
    tasks.register("snapshotLicenseManifest") {
        description = "Snapshot the committed aboutlibraries.json before regeneration"
        // Gate plumbing: never UP-TO-DATE, must capture the pre-export content every run.
        outputs.upToDateWhen { false }
        val source = licenseManifestFile
        val target = licenseManifestSnapshot
        doLast {
            val out = target.get().asFile
            out.parentFile.mkdirs()
            out.writeText(if (source.exists()) source.readText() else "")
        }
    }

tasks.named("exportLibraryDefinitions") {
    mustRunAfter(snapshotLicenseManifest)
}

tasks.register("verifyLicenses") {
    group = "verification"
    description = "Fail if the committed aboutlibraries.json is out of sync with the dependency catalog"
    dependsOn(snapshotLicenseManifest, "exportLibraryDefinitions")
    outputs.upToDateWhen { false }
    val committed = licenseManifestSnapshot
    val regenerated = licenseManifestFile
    doLast {
        if (committed.get().asFile.readText() != regenerated.readText()) {
            throw GradleException(
                "OSS license manifest is out of sync with the dependency catalog:\n" +
                    " - app/sharedUI/src/commonMain/composeResources/files/aboutlibraries.json\n" +
                    "exportLibraryDefinitions has regenerated it in place — review the diff and commit the result.",
            )
        }
    }
}

kotlin {
    // Android target using new AGP 9.0-compatible plugin
    android {
        namespace = "com.calypsan.listenup.client.composeapp"

        // Enable Android resources (opt-in required with new KMP plugin)
        androidResources { enable = true }

        // Enable Android host tests (JVM-based unit tests)
        // isIncludeAndroidResources = true merges AndroidManifest + transitive AAR
        // manifests (notably ui-test-manifest's `androidx.activity.ComponentActivity`
        // launcher entry) so Robolectric-hosted Compose UI tests can resolve the
        // activity that `createComposeRule()` launches.
        withHostTest {
            isIncludeAndroidResources = true
        }

        lint {
            checkDependencies = true
        }
    }

    sourceSets {
        androidMain.dependencies {
            implementation(libs.compose.ui.tooling.preview)
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.core.splashscreen)

            // Koin Android-specific
            implementation(libs.koin.android)

            // SLF4J Android backend, compile-time only: ListenUpAndroidLogProvider wraps its
            // ServiceProvider to tee every log line into the on-device FileLogSink. The
            // runtime dep stays in :app:androidApp — compileOnly keeps slf4j-android off the
            // androidHostTest classpath, where its static init calls the unmocked
            // android.util.Log and crashes every host test that touches a logger.
            compileOnly(libs.slf4j.android)

            // Navigation 3 Android-specific (deep linking)
            implementation(libs.androidx.navigation3.ui.android)

            // WorkManager for background sync
            implementation(libs.androidx.work.runtime.ktx)

            // Media3 for audio playback
            implementation(libs.media3.exoplayer)
            implementation(libs.media3.exoplayer.hls)
            implementation(libs.media3.session)
            implementation(libs.media3.datasource.okhttp)
            implementation(libs.media3.cast)

            // Async/Future support for Media3 callbacks
            implementation(libs.concurrent.futures)

            // Window (foldable posture awareness)
            implementation(libs.androidx.window)

            // kotlinx-io: wrap a SAF OutputStream as a RawSink to stream backup downloads to disk
            implementation(libs.kotlinx.io.core)

            // Firebase Cloud Messaging (push notifications) + ProcessLifecycleOwner
            // (foreground/background observation for registration timing)
            implementation(libs.firebase.messaging)
            implementation(libs.androidx.lifecycle.process)

            // AppFunctions: the assistant functions in client/appfunctions (Android 16+)
            implementation(libs.androidx.appfunctions)

            // Glance: the home-screen widget in client/widget
            implementation(libs.androidx.glance.appwidget)
        }
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.androidx.graphics.shapes)
            implementation(libs.compose.ui)
            implementation(libs.compose.components.resources)
            implementation(libs.compose.ui.tooling.preview)
            implementation(libs.compose.components.ui.tooling.preview)
            implementation(libs.androidx.lifecycle.viewmodelCompose)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            implementation(projects.app.sharedLogic)
            implementation(projects.contract)

            // Navigation 3 (multiplatform)
            implementation(libs.navigation3.ui)

            // Navigation 3 ViewModel decorator add-on (multiplatform — per-entry ViewModelStore scoping)
            implementation(libs.androidx.lifecycle.viewmodel.navigation3)

            // Material 3 Adaptive (multiplatform)
            implementation(libs.material3.adaptive)
            implementation(libs.material3.adaptive.layout)
            implementation(libs.material3.adaptive.navigation)

            // Koin (shared across platforms)
            implementation(libs.koin.core)
            implementation(libs.koin.compose)
            implementation(libs.koin.compose.viewmodel)

            // Markdown Rendering (multiplatform)
            implementation(libs.markdown.renderer.m3)

            // Kotlin libraries (shared)
            implementation(libs.kotlin.logging)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)

            // Coil for image loading (multiplatform)
            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor3)

            // AboutLibraries — open-source license loader (compose-m3 includes core + compose-core)
            implementation(libs.aboutlibraries.compose.m3)
        }
        getByName("androidHostTest") {
            dependencies {
                implementation(libs.kotlinx.coroutines.test)
                implementation(libs.mokkery.runtime)

                // Kotest — canonical FunSpec framework for new androidHostTest tests.
                // The runner is the JUnit5 platform engine; junit-vintage-engine keeps
                // the pre-existing JUnit4 tests (Robolectric, Compose UI) discoverable
                // once testAndroidHostTest switches to useJUnitPlatform().
                implementation(libs.bundles.kotest)
                runtimeOnly(libs.junit.vintage.engine)

                // Phase A NavDisplay test harness
                implementation(libs.robolectric)
                implementation(libs.androidx.compose.ui.test.junit4)
                implementation(libs.androidx.compose.ui.test.manifest)
                implementation(libs.androidx.navigation3.ui.android)
                implementation(libs.androidx.lifecycle.viewmodel.navigation3)
                implementation(libs.koin.test)

                // Fills the app's own database for tests that run its whole graph.
                implementation(libs.androidx.sqlite.bundled)

                // The wallpaper colour schemes Android makes at a raised contrast setting, for contrast tests.
                implementation(libs.materialkolor.utilities)

                // WorkManager test helpers — TestListenableWorkerBuilder provides valid
                // WorkerParameters for worker-routing tests in ListenUpWorkerFactory.
                implementation(libs.androidx.work.testing)
            }
        }
    }
}

// SQLite built for this machine, for host tests that run the app's whole graph, its database included: the Android build
// of the driver has it for devices only. The tests load it through testing/HostSqlite.kt.
val hostSqlite by configurations.creating { isTransitive = false }
dependencies { hostSqlite(libs.androidx.sqlite.bundled.jvm) }
val unpackHostSqlite by tasks.registering(Sync::class) {
    val osName = System.getProperty("os.name")
    val platform =
        if (osName.startsWith("Mac")) {
            "osx"
        } else if (osName.startsWith("Windows")) {
            "windows"
        } else {
            "linux"
        }
    val processor = if (System.getProperty("os.arch") == "aarch64") "arm64" else "x64"
    val archives = serviceOf<ArchiveOperations>()
    from(hostSqlite.elements.map { jars -> jars.map { archives.zipTree(it) } }) {
        include("natives/${platform}_$processor/*")
        eachFile { path = name }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("host-sqlite"))
}

// Kotest's runner is the JUnit5 platform engine, so the Android host test task runs on the
// JUnit Platform; junit-vintage-engine (added to androidHostTest) keeps the pre-existing
// JUnit4 tests (Robolectric and Compose UI) discoverable.
// The AGP KMP plugin registers testAndroidHostTest lazily, so match it by name.
tasks.withType<Test>().configureEach {
    if (name == "testAndroidHostTest") {
        useJUnitPlatform()
        // Kover's line data and Robolectric's Android versions stay for the whole run: 530 MB live, over the 512m default.
        maxHeapSize = "1g"
        dependsOn(unpackHostSqlite)
        systemProperty("listenup.hostSqlite", unpackHostSqlite.get().destinationDir.path)
        forwardKotestFilterProperties()
    }
}

// "Did this lane actually run?" guards, not coverage targets (canon-alignment plan A3) — a collapsed
// classpath still reports BUILD SUCCESSFUL with zero failures, which is worse than a run that fails
// outright. A finalizer counts each lane's JUnit XML after the run (build-logic's TestDiscoveryFloor.kt),
// so it reads the TASK TOTAL across forked workers and still fires when a lane found nothing at all.
//
// Each catches COLLAPSE, not attrition. Deliberately not a ratchet — a floor set just under the current
// count fails honest deletions and trains people to edit the number without reading it.
// 2,420 ran green on 2026-11-21 on two engines: 1,778 JUnit4 tests (Robolectric and Compose UI, through the
// vintage engine) and 642 Kotest. The floor sits above the larger engine's count, so losing either engine
// fails it, and one anchor per engine names which one went.
failBelowDiscoveredTestCount(
    "testAndroidHostTest",
    floor = 2050,
    anchorSpecs =
        listOf(
            "com.calypsan.listenup.client.playback.PlaybackErrorHandlerTest",
            "com.calypsan.listenup.client.di.PlaybackModuleVerifyTest",
        ),
)

// Compose UI tooling for Android preview support
dependencies {
    "androidRuntimeClasspath"(libs.compose.ui.tooling)
    // Generates the AppFunctions service, its function ids and the assets XML the system indexes.
    add("kspAndroid", libs.androidx.appfunctions.compiler)
}

// The `generateStrings` / `verifyStrings` tasks come from the `listenup.localization` convention
// plugin. The Compose resource-processing tasks must see the generated strings.xml, so make them
// depend on generation (reference by name — the plugin registers it lazily).
tasks
    .matching {
        it.name.startsWith("generateComposeResClass") ||
            it.name.startsWith("convertXmlValueResources") ||
            it.name.startsWith("copyNonXmlValueResources") ||
            it.name.startsWith("prepareComposeResources") ||
            it.name.startsWith("generateActualResourceCollectors")
    }.configureEach {
        dependsOn("generateStrings")
        // `exportLibraryDefinitions` also writes into composeResources (aboutlibraries.json) but is kept
        // out of the normal build graph (comment above — only runs when explicitly invoked / via
        // `verifyLicenses`). Order the resource copy *after* it when both are scheduled so Gradle's
        // producer→consumer validation passes, without forcing the export into every build.
        mustRunAfter("exportLibraryDefinitions")
    }

// TEMPORARY: a KMP Android library never packages KSP resource outputs, and the AppFunctions compiler writes its
// `assets/<name>.xml` as one (its `appFunctionsXmlLocation` option races the asset merge on a clean build) — an
// upstream gap in AGP's KMP library plugin and the AppFunctions compiler. Copy the XML into a generated asset source
// with a real task edge after KSP, so a clean build packages it; remove once either side packages it itself.
abstract class SyncAppFunctionAssets : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val kspResources: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun sync() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        out.mkdirs()
        kspResources.asFileTree
            .matching { include("assets/*.xml") }
            .forEach { it.copyTo(out.resolve(it.name)) }
    }
}

val syncAppFunctionAssets =
    tasks.register<SyncAppFunctionAssets>("syncAppFunctionAssets") {
        val ksp = tasks.named<com.google.devtools.ksp.gradle.KspAATask>("kspAndroidMain")
        kspResources.from(ksp.flatMap { it.kspConfig.resourceOutputDir })
    }

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(syncAppFunctionAssets, SyncAppFunctionAssets::outputDir)
    }
}
