import com.calypsan.listenup.gradle.useStrictKotestEquality

/*
 * Convention for the native-server KMP module (:server): JDK-21 toolchain, plus the compiler setup
 * every multiplatform module shares (listenup.kmp.compiler).
 *
 * Deliberately minimal — targets, cinterops, binaries, and per-target options
 * (e.g. the JVM target's JvmTarget.JVM_21) stay in the module's own build script.
 */
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("listenup.detekt")
    id("listenup.kmp.compiler")
}

// The JDK every module compiles with; pinned so a newer local or daemon JDK can't shift validation.
val pinnedJdk = 21

kotlin {
    // Pin compilation to JDK 21 so a newer local/daemon JDK can't shift validation.
    jvmToolchain(pinnedJdk)
}

// Kotest's shouldBe is plain equals in every JVM test task (see KotestEquality.kt).
tasks.withType<Test>().configureEach { useStrictKotestEquality() }
