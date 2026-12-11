import com.calypsan.listenup.gradle.LISTENUP_FREE_COMPILER_ARGS
import com.calypsan.listenup.gradle.LISTENUP_MAIN_ONLY_COMPILER_ARGS
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.ReturnValueCheckerMode
import org.jetbrains.kotlin.gradle.plugin.getKotlinPluginVersion
import org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

/*
 * How every multiplatform module compiles: the FREE args on every compilation, the MAIN_ONLY args on
 * production compilations, the return-value checker, and no warnings. Applied by listenup.kmp.library,
 * listenup.kmp.server, and directly by :app:webApp, which is an application and takes neither.
 */
plugins {
    id("org.jetbrains.kotlin.multiplatform")
}

kotlin {
    // A warning is either fixed or the code says why it stands; none accumulate.
    compilerOptions { allWarningsAsErrors.set(true) }

    // Tests drive time with kotlinx-coroutines-test, whose dispatchers are still experimental API.
    // Production code opts in where it uses an experimental API, so a reader sees it there.
    sourceSets.configureEach {
        // `ifOrNull`, `onTrue` and `onFalse` (Kotlin 2.5), used wherever they read better.
        languageSettings.optIn("kotlin.ExperimentalStdlibApi")
        if (name.endsWith("Test")) languageSettings.optIn("kotlinx.coroutines.ExperimentalCoroutinesApi")
    }

    // Production code treats every call's result as must-use; a value it means to drop says so with
    // `val _ =` or `@IgnorableReturnValue`. Tests stay on Check: Kotest's assertion DSL returns values
    // that a test reads for their side effect.
    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    returnValueCheckerMode.set(ReturnValueCheckerMode.Full)

    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    returnValueCheckerModeForTests.set(ReturnValueCheckerMode.Check)

    targets.configureEach {
        compilations.configureEach {
            // Test compile tasks (compileTestKotlin*, compile*UnitTestKotlin*, …) contain "Test";
            // anything else is a production (main) compilation that must enforce AppResult must-use.
            val isMainCompilation = !compileKotlinTaskName.contains("Test", ignoreCase = true)
            compileTaskProvider.configure {
                compilerOptions {
                    freeCompilerArgs.addAll(LISTENUP_FREE_COMPILER_ARGS)
                    if (isMainCompilation) {
                        freeCompilerArgs.addAll(LISTENUP_MAIN_ONLY_COMPILER_ARGS)
                    }
                }
            }
        }
    }
}

// kotlin-test follows the compiler. Libraries bring it in at their own Kotlin (koin-test brings
// 2.3.20), and on JS a klib older than the compiler's ABI fails the compile outright.
val kotlinVersion = getKotlinPluginVersion()
configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin" && requested.name.startsWith("kotlin-test")) {
            useVersion(kotlinVersion)
            because("kotlin-test must match the Kotlin compiler's ABI")
        }
    }
}

// Kotlin/JS emits ES2020, so a Kotlin `Long` is a native `BigInt` instead of an emulated object.
// Every JS compilation targets the same edition: the web app links them into one bundle.
kotlin.targets.withType<KotlinJsIrTarget>().configureEach {
    compilerOptions {
        target.set("es2020")
        // Dividing an Int by zero throws in the browser, as it does on the JVM and native, instead of yielding 0.
        freeCompilerArgs.add("-Xinteger-division-check")
    }
}

// Swift Export compiles bridge code it generates from our dependencies' APIs (kotlinx-coroutines,
// Ktor, kotlinx-datetime), and that code warns on things only the generator can change. That one
// compilation keeps warnings as warnings; everything we write stays strict.
tasks
    .withType<KotlinCompilationTask<*>>()
    .matching { it.name.startsWith("compileSwiftExportMain") }
    .configureEach { compilerOptions.allWarningsAsErrors.set(false) }
