plugins {
    // this is necessary to avoid the plugins to be loaded multiple times
    // in each subproject's classloader
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidLibrary) apply false
    alias(libs.plugins.androidKmpLibrary) apply false
    alias(libs.plugins.androidTest) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.kotlinJvm) apply false
    alias(libs.plugins.androidx.baselineprofile) apply false
    alias(libs.plugins.aboutlibraries) apply false
    alias(libs.plugins.googleServices) apply false

    // Quality Tools
    alias(libs.plugins.detekt)
    // Note: Kover coverage is applied per-module — see each module's build file.
    // It now covers the androidKmpLibrary modules (:contract, :app:sharedLogic,
    // :app:sharedUI) alongside the JVM-pure ones (:server, :tools:rpc-guard-ksp).
    // The long-standing note here claimed Kover was incompatible with the
    // com.android.kotlin.multiplatform.library plugin; that stopped being true at some
    // point before Kover 0.9.9, which generates per-variant artifacts (Android, JVM,
    // Desktop) for those modules — verified 2026-08-04 by applying it and reading the
    // reports. Coverage is a signal, not a gate: there is deliberately no verify rule.
}

// =============================================================================
// JS TOOLCHAIN - npm dependency overrides
// =============================================================================
// mocha (still resolved into the yarn lockfile by the Kotlin Multiplatform Gradle plugin
// because every `js { browser() }` target registers karma's test dependencies, although no
// project test runs under karma) depends on serialize-javascript ^6.0.2, and every version up to and
// including 7.0.2 carries GHSA-5c6j-r48x-rmvq — a high-severity RCE via unescaped
// RegExp.flags, itself an incomplete fix for CVE-2020-7660. It fails CI's dependency-review
// gate, which is set to fail-on-severity: high.
//
// Pinned rather than suppressed. This is build-time-only tooling that never reaches a shipped
// artifact, and the injection needs attacker-controlled input to serialize() — which here is
// our own test titles — so the practical risk is low. But "it's only build tooling" is exactly
// the reasoning that normalises supply-chain risk, and a pin costs nothing.
//
// Remove when mocha ships a release depending on >= 7.1.3 (mochajs/mocha#5781). 7.1.3, not
// 7.0.3: GHSA-qj8w-gfj5-8c6v (CPU-exhaustion DoS via crafted array-like objects) is open
// through 7.0.4, and GHSA-m5mm-p8h7-m29v / CVE-2026-115897 (XSS via an unescaped `</script`
// at the end of a serialized string) through 7.1.2.
//
// ktor-client-core 3.6.0's js artifact declares an *exact* "ws": "8.20.1", which the Kotlin
// Multiplatform Gradle plugin copies into every generated package.json. Everything below 8.21.0
// carries GHSA-96hv-2xvq-fx4p / CVE-2026-48779 — a high-severity memory-exhaustion DoS where a
// flood of tiny frames allocates far past the documented limit and kills the process. Our other
// two ws consumers (engine.io, webpack-dev-server) already float past 8.21.0 and are unaffected;
// only Ktor's exact pin holds the tree back. The pin is 8.23.x because everything below 8.23.0 also
// carries a memory-exhaustion DoS through unbounded automatic pong responses.
//
// Remove when Ktor bumps its declared ws floor to >= 8.23.0.
//
// mocha 11 declares diff ^7.0.0, and every diff below 8.0.3 carries GHSA-73rr-hh4g-fpgx (a
// low-severity ReDoS in parsePatch). diff has no 7.x fix, and the mocha that takes a fixed diff
// (12.x, diff ^9) is outside the ^11.7.6 range this Kotlin Gradle plugin pins. Same build-only
// lane; mocha calls only createPatch and diffWordsWithSpace, which diff 8.x still exports.
//
// Remove when the Kotlin Gradle plugin moves its mocha to a release that declares diff >= 8.0.3.
//
// karma's http-proxy resolves follow-redirects ^1.0.0 to 1.16.1, which carries
// GHSA-mrwp-f3q8-3g9p (1.16.0–1.16.1: custom credential headers survive a cross-realm redirect). 1.16.2
// is the patch release; same build-only lane.
//
// Remove when the lockfile resolves follow-redirects >= 1.16.2 on its own.
//
// mocha 11 declares glob ^10.4.5 and minimatch ^9.0.5, and karma-webpack minimatch ^9.0.3. Every glob
// from 9.0.0 through 14.0.1 carries GHSA-3g3m-2fjr-6pw4 (an aborted walk keeps reading directories), and
// every minimatch from 7.0.0 below 11.0.1 carries GHSA-g3hv-75wg-m249 (a denial of service through globparts
// amplification); 11.0.6 through 11.0.9 also carry a matcher-cache bypass, fixed in 11.0.10. Neither has a
// fix on the line its consumer declares, so these are major moves — scoped to those three consumers by path,
// because the glob 7 and minimatch 3 that karma and rimraf take sit outside both windows and must stay where
// they are. Same build-only lane: no task runs mocha or karma.
//
// Remove when the Kotlin Gradle plugin moves to a mocha that declares glob >= 14.0.2 and minimatch >= 11.0.10,
// and karma-webpack to a release that declares minimatch >= 11.0.10.
//
// After changing any resolution here, regenerate the lockfile with
// `./gradlew rootPackageJson --rerun kotlinUpgradeYarnLock`: rootPackageJson does not treat the
// resolutions as an input, so a plain kotlinUpgradeYarnLock installs against the stale package.json.
plugins.withType<org.jetbrains.kotlin.gradle.targets.js.yarn.YarnPlugin> {
    the<org.jetbrains.kotlin.gradle.targets.js.yarn.YarnRootExtension>().apply {
        resolution("serialize-javascript", "7.1.4")
        resolution("ws", "8.23.2")
        resolution("diff", "8.0.4")
        resolution("follow-redirects", "1.16.2")
        resolution("**/mocha/glob", "14.0.6")
        resolution("**/mocha/minimatch", "11.0.10")
        resolution("**/karma-webpack/minimatch", "11.0.10")
        // The default drops kotlin-js-store/ at the repo root, which the five-directory root
        // layout has no slot for. It is build machinery (KGP's yarn lockfile, which still pins
        // karma, mocha and webpack because the `js { browser() }` targets declare them), so it
        // lives under tools/ — and goes away when no module's JS target uses `browser()`.
        lockFileDirectoryProperty.set(layout.projectDirectory.dir("tools/kotlin-js-store"))
    }
}

// =============================================================================
// DETEKT - Static Analysis
// =============================================================================
detekt {
    buildUponDefaultConfig = true
    config.setFrom("$rootDir/tools/detekt/detekt.yml")
    baseline = file("$rootDir/tools/detekt/baseline.xml")
    parallel = true
    source.setFrom(
        "$rootDir/contract/src/commonMain/kotlin",
        "$rootDir/contract/src/androidMain/kotlin",
        "$rootDir/contract/src/iosMain/kotlin",
        "$rootDir/contract/src/tvosMain/kotlin",
        "$rootDir/contract/src/jvmMain/kotlin",
        "$rootDir/contract/src/appleMain/kotlin",
        "$rootDir/contract/src/linuxMain/kotlin",
        "$rootDir/contract/src/nativeMain/kotlin",
        "$rootDir/app/sharedLogic/src/commonMain/kotlin",
        "$rootDir/app/sharedLogic/src/androidMain/kotlin",
        "$rootDir/app/sharedLogic/src/iosMain/kotlin",
        "$rootDir/app/sharedLogic/src/tvosMain/kotlin",
        "$rootDir/app/sharedLogic/src/coverThemeMain/kotlin",
        "$rootDir/app/sharedLogic/src/coverThemeTest/kotlin",
        "$rootDir/app/sharedLogic/src/bundledSqliteMain/kotlin",
        "$rootDir/app/sharedLogic/src/appleMain/kotlin",
        "$rootDir/app/sharedLogic/src/jvmMain/kotlin",
        "$rootDir/app/sharedLogic/src/jvmTest/kotlin",
        "$rootDir/app/sharedUI/src/commonMain/kotlin",
        "$rootDir/app/sharedUI/src/androidMain/kotlin",
        "$rootDir/server/src/commonMain/kotlin",
        "$rootDir/server/src/jvmMain/kotlin",
        "$rootDir/server/src/linuxX64Main/kotlin",
        "$rootDir/server/src/linuxMain/kotlin",
        "$rootDir/server/src/commonTest/kotlin",
        "$rootDir/server/src/jvmTest/kotlin",
        "$rootDir/server/src/linuxX64Test/kotlin",
        "$rootDir/tools/rpc-guard-ksp/src/main/kotlin",
        "$rootDir/tools/rpc-guard-ksp/src/test/kotlin",
        // The js source sets. Absent until now, which meant every Kotlin file behind the web
        // client — the browser store actuals, and now the Compose HTML body — was silently
        // unlinted. A static-analysis gate that runs over less code than you think is worse
        // than one that fails, because it reports green either way.
        "$rootDir/contract/src/jsMain/kotlin",
        "$rootDir/app/sharedLogic/src/jsMain/kotlin",
        "$rootDir/app/webApp/src/jsMain/kotlin",
        "$rootDir/app/webApp/src/jsTest/kotlin",
        // The test source sets that were never here. commonTest alone is 360 files — the client's
        // largest test source set — and sharedUI's androidHostTest another 119, none of it ever
        // analysed. Found the same way as jsMain above: moving files out of commonTest dragged
        // pre-existing violations into scope, which is the only way an unlisted directory ever
        // announces itself. Every source set on disk with a .kt file is now listed.
        "$rootDir/app/sharedLogic/src/commonTest/kotlin",
        "$rootDir/app/sharedLogic/src/androidHostTest/kotlin",
        "$rootDir/app/sharedLogic/src/appleTest/kotlin",
        "$rootDir/app/sharedUI/src/androidHostTest/kotlin",
        "$rootDir/contract/src/commonTest/kotlin",
        "$rootDir/contract/src/jvmTest/kotlin",
        "$rootDir/app/baselineprofile/src/main/kotlin",
        "$rootDir/app/storeshots/src/main/kotlin",
        // tools/build-logic is an included build, so its own `detekt` task never runs from here;
        // listing its four source dirs is the only way the convention plugins and the custom
        // detekt rules get the same rules as the code they gate.
        "$rootDir/tools/build-logic/convention/src/main/kotlin",
        "$rootDir/tools/build-logic/convention/src/test/kotlin",
        "$rootDir/tools/build-logic/detekt-rules/src/main/kotlin",
        "$rootDir/tools/build-logic/detekt-rules/src/test/kotlin",
    )
}

// The root task is the untyped pass over every source directory above; each module's own `detekt` runs its
// type-resolved pass (the `listenup.detekt` convention). Depending on them here makes `detekt` mean both
// wherever it is named — `./gradlew detekt` on CI, and verifyLocal's dependsOn, where a bare "detekt"
// resolves to this root task alone and would otherwise skip every typed pass.
tasks.named("detekt") {
    dependsOn(provider { subprojects.mapNotNull { it.tasks.findByName("detekt") } })
}

dependencies {
    // Formatting is owned by ktlint, so the detekt formatting plugin
    // (renamed detekt-formatting → detekt-rules-ktlint-wrapper in 2.0) is omitted.
    detektPlugins("com.calypsan.listenup.build-logic:detekt-rules:0.0.1")
}

// =============================================================================
// KTLINT - Code Formatting
// =============================================================================
// TEMPORARY: ktlint runs directly instead of through Spotless. Kotlin 2.5's positional destructuring
// (`val [a, b] = pair`) needs ktlint 2, whose parser is Kotlin 2.5's, and Spotless cannot load ktlint 2
// until https://github.com/diffplug/spotless/pull/3207 ships. Return to Spotless's ktlint step then.
val ktlint = configurations.dependencyScope("ktlint")
val ktlintClasspath =
    configurations.resolvable("ktlintClasspath") {
        extendsFrom(ktlint.get())
        // ktlint ships a self-contained (shaded) jar; take it, so its Kotlin compiler cannot clash with another.
        attributes { attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.SHADOWED)) }
    }

dependencies {
    add(ktlint.name, libs.ktlint.cli)
}

// Source roots for ktlint, discovered by a walk that PRUNES `build` rather than filtering it.
//
// The distinction is the whole fix. `target("**/*.kt")` roots its file tree at the repo root, and
// Gradle snapshots a filtered tree by snapshotting the root directory in full and applying the
// filter afterwards — so `targetExclude("**/build", ...)` never stopped the walk descending into
// build/. It raced the transient files tests create and delete there (sharedLogic's
// `e2e-retries.log` is the reliable offender) and failed the whole gate with "Could not read path"
// on a file the formatter has no interest in and would never have formatted.
//
// Rooting each tree at a module's `src/` removes the race by construction: no `src/` directory in
// this repo contains a `build/` (or `node_modules/`), so there is nothing transient in the walk.
// Coverage is unchanged — every .kt file in the repo lives under some `src/`.
//
// Discovered rather than hardcoded so a new module is covered the day it appears. `EXPECTED_MODULE_DIRS`
// pins the module list for Konsist, but nothing would connect a hardcoded list here to it, and
// silently-unformatted code is a worse failure than a slow walk.
//
// Hidden directories (`.git`, `.gradle`, `.claude/worktrees`, …) are never source — Konsist prunes them
// the same way, and walking `.claude/worktrees` made local lint check other branches' work in progress
// (and the formatter rewrite it) while CI never saw those directories.
val isWalkedDirectory: (File) -> Boolean = { it.name !in setOf("build", "node_modules") && !it.name.startsWith(".") }

val kotlinSourceRoots: List<File> =
    rootDir
        .walkTopDown()
        .onEnter(isWalkedDirectory)
        .filter { it.isDirectory && it.name == "src" }
        .toList()

// Build scripts live at project roots, beside the `build/` dirs, so they cannot be src-rooted like the
// sources above. They are handed over as a concrete FILE LIST: a list of files has no directory left to
// walk, so it cannot race either.
val gradleScripts: List<File> =
    rootDir
        .walkTopDown()
        .onEnter(isWalkedDirectory)
        .filter { it.isFile && it.name.endsWith(".gradle.kts") }
        .toList()

// Like Spotless's `suppressLintsFor`, a line-length finding is reported but never fails the task: detekt's
// MaxLineLength owns the limit. The rule itself must stay ENABLED (see .editorconfig): ktlint's wrapping
// rules read a disabled max-line-length as "no limit" and join lines at any length.
fun registerKtlint(
    name: String,
    summary: String,
    vararg flags: String,
) = tasks.register<JavaExec>(name) {
    group = "formatting"
    description = summary
    val targets = files(kotlinSourceRoots.map { fileTree(it) { include("**/*.kt") } }, gradleScripts)
    val root = rootDir
    val report = layout.buildDirectory.file("ktlint/$name.txt")
    inputs.files(targets)
    classpath = files(ktlintClasspath)
    mainClass.set("io.github.ktlint.core.Main")
    workingDir = root
    isIgnoreExitValue = true
    args(*flags, "--relative", "--patterns-from-stdin=", "--reporter=plain,output=${report.get().asFile}")
    // The file list goes in on stdin, NUL-delimited: thousands of paths are too many for a command line,
    // and ktlint 2.0.0 does not split on its documented newline default.
    doFirst {
        report
            .get()
            .asFile.parentFile
            .mkdirs()
        standardInput = targets.joinToString("\u0000") { it.relativeTo(root).path }.byteInputStream()
    }
    doLast {
        val exit = executionResult.get().exitValue
        val findings =
            report
                .get()
                .asFile
                .readLines()
                .filter { Regex("""^\S+:\d+:\d+: """).containsMatchIn(it) }
        val failing = findings.filterNot { it.endsWith("(standard:max-line-length)") }
        failing.forEach { logger.error(it) }
        check(failing.isEmpty()) { "ktlint found ${failing.size} problem(s); run ./gradlew ktlintFormat" }
        check(exit == 0 || findings.isNotEmpty()) { "ktlint exited $exit without a finding; see its output above" }
    }
}

registerKtlint("ktlintCheck", "Fails on any Kotlin source or build script that ktlint would change.")
registerKtlint("ktlintFormat", "Formats every Kotlin source and build script with ktlint.", "--format")

// VERIFY LOCAL — one-shot local equivalent of the Linux-lane CI gates (mirrors ci.yml Lint + Test (JVM)).
// Native server lane excluded (needs system libs + long native compiles) — run per CLAUDE.md "Pushing".
// Parity with ci.yml's task lists is pinned by VerifyLocalParityTest (build-logic/convention) — it
// fails this very task when the lists diverge.
tasks.register("verifyLocal") {
    group = "verification"
    description = "Runs the local equivalent of every Linux-lane CI gate (Lint + Test (JVM))."
    dependsOn(
        "ktlintCheck",
        "detekt",
        ":app:sharedUI:verifyStrings",
        ":app:sharedUI:verifyLicenses",
        ":app:sharedUI:verifySwiftStringKeys",
        ":app:sharedLogic:compileCommonMainKotlinMetadata",
        // The web seam check — mirrors the "Compile shared modules for JS" step in ci.yml.
        // NB: no parentheses in this comment — VerifyLocalParityTest parses the dependsOn list
        // with a regex that stops at the first closing paren.
        ":contract:compileKotlinJs",
        ":app:sharedLogic:compileKotlinJs",
        // Their JS test compiles too: no lane runs those tests, so nothing else would notice them break.
        ":contract:compileTestKotlinJs",
        ":app:sharedLogic:compileTestKotlinJs",
        ":contract:jvmTest",
        ":app:sharedLogic:jvmTest",
        ":app:sharedLogic:testAndroidHostTest",
        ":server:konsistTest",
        ":server:jvmTest",
        ":app:sharedUI:testAndroidHostTest",
        ":tools:rpc-guard-ksp:test",
    )
    // build-logic is an included build (settings.gradle.kts: includeBuild("tools/build-logic")) — a plain
    // ":build-logic:convention:test" string would be resolved against this build's project tree and
    // fail, so address the task through the composite-build API.
    dependsOn(gradle.includedBuild("build-logic").task(":convention:test"))
    dependsOn(gradle.includedBuild("build-logic").task(":detekt-rules:test"))
}
