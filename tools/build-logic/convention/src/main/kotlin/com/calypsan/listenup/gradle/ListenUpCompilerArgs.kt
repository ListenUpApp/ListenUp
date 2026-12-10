package com.calypsan.listenup.gradle

/**
 * Project-wide Kotlin compiler args — THE single source. Consumed by:
 *  - listenup.kmp.compiler (contract, sharedLogic, sharedUI through listenup.kmp.library, server
 *    through listenup.kmp.server, and webApp directly): FREE args on every compilation; MAIN_ONLY
 *    args on production compilations.
 *  - listenup.jvm (rpc-guard-ksp): FREE args on every compilation.
 * The return-value checker's mode is not a flag: the conventions set it through the Gradle DSL.
 * Never inline copies of these flags in a module build script.
 *
 * Flags (all experimental -X flags — an unrecognized -X flag is a WARNING, so a
 * Kotlin bump can disarm them silently):
 *  - `-Xexpect-actual-classes` — silence the expect/actual-classes beta warning (KMP).
 *  - `-Xwarning-level=RETURN_VALUE_NOT_USED:error` — promote the unused-return-value
 *    diagnostic to a build error in production code (an ignored `AppResult` is a
 *    swallowed error). The checker itself is on by default since Kotlin 2.5.0 and
 *    covers `@MustUseReturnValues` scopes (the `AppResult` repository surface; see
 *    `AppResultSurfaceIsMustUseRule`).
 *  - `-Xfull-value-classes` is deliberately ABSENT: with it on, Swift Export's generated
 *    initializer for a value class (`BookId(value:)` from Swift) dereferences null and
 *    crashes the app. Reproduced and confirmed on Kotlin 2.5.0 / Xcode 27.2; re-test
 *    before adding it.
 *
 * ON EVERY KOTLIN BUMP, re-validate:
 *  1. `./gradlew :build-logic:convention:test` — `ReturnValueGuardCanaryTest` is the
 *     tripwire: it compiles a fixture with these exact constants and fails if the
 *     checker/escalation flags stop producing a compile error.
 *  2. If the canary's version-pin test fails, bump kctfork in lockstep (it is
 *     compiler-locked) before concluding the flags broke.
 *  3. If a flag was renamed/stabilized, update it HERE (one place) and re-run the
 *     canary; its "no flags" control test proves the checker is still default-on.
 */
val LISTENUP_FREE_COMPILER_ARGS: List<String> =
    listOf(
        "-Xexpect-actual-classes",
        "-Xname-based-destructuring=name-mismatch",
        "-Xcollection-literals",
        "-Xcompanion-blocks-and-extensions",
        "-Xstrict-equality-for-structural-classes",
        "-Xexplicit-context-arguments",
        "-Xskip-prerelease-check",
    )

/**
 * Compiler args applied to MAIN (production) compilations only — never test.
 *
 * - `-Xwarning-level=RETURN_VALUE_NOT_USED:error` — an ignored `AppResult` is a swallowed error,
 *   so promote that one diagnostic to a build failure in production code, without flipping global
 *   `warningsAsErrors`. Test code is deliberately left at warning level: Kotest's assertion DSL
 *   (`shouldBe`, `withClue`, `shouldBeInstanceOf`, …) is library-annotated must-use, so elevating
 *   it there would turn ordinary test-helper patterns into build errors. The enforcement that
 *   matters — production must not drop an `AppResult` — lives here.
 */
val LISTENUP_MAIN_ONLY_COMPILER_ARGS: List<String> =
    listOf(
        "-Xwarning-level=RETURN_VALUE_NOT_USED:error",
    )
