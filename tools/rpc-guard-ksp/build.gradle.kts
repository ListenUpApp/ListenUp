plugins {
    id("listenup.jvm")
    alias(libs.plugins.kover)
}

dependencies {
    implementation(libs.ksp.symbol.processing.api)

    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.kctfork.ksp)
    // Required so the source stubs compiled inside kctfork tests can resolve @Rpc,
    // AppResult<T>, and RpcEvent<T> — these are the types the processor validates.
    testImplementation(libs.kotlinx.rpc.core)
    testImplementation(project(":app:sharedLogic"))
    testImplementation(project(":contract"))
    // The behaviour specs construct the compiled guards, whose constructor takes a KLogger.
    testImplementation(libs.kotlin.logging)
}

tasks.test {
    useJUnitPlatform()
}

// The specs run the Kotlin compiler in this JVM through kctfork. Kover's agent would instrument the
// compiler too, adding a `$jacocoData` boolean array to each class, and Kotlin 2.5's
// `PsiTokenUtilsKt` reads every static field of `KtNodeTypes` as a token type, so it dies on that
// array and every compilation fails. Coverage is for this module's code, never the compiler's.
kover {
    currentProject {
        instrumentation {
            excludedClasses.add("org.jetbrains.kotlin.*")
        }
    }
}
