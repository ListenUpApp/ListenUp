import com.calypsan.listenup.gradle.listenUpJdk
import com.calypsan.listenup.gradle.grantNativeAccess
import com.calypsan.listenup.gradle.useStrictKotestEquality

/*
 * Convention for the native-server KMP module (:server): the catalog's JDK toolchain, plus the compiler setup
 * every multiplatform module shares (listenup.kmp.compiler).
 *
 * Deliberately minimal — targets, cinterops, binaries, and per-target options
 * stay in the module's own build script.
 */
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("listenup.detekt")
    id("listenup.kmp.compiler")
}

kotlin {
    jvmToolchain(listenUpJdk)
}

// Every JVM test task: Kotest's shouldBe is plain equals (KotestEquality.kt), and native libraries
// load without a warning (NativeAccess.kt).
tasks.withType<Test>().configureEach {
    useStrictKotestEquality()
    grantNativeAccess()
}
