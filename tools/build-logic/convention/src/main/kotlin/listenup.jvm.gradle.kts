import com.calypsan.listenup.gradle.LISTENUP_FREE_COMPILER_ARGS
import com.calypsan.listenup.gradle.listenUpJdk
import com.calypsan.listenup.gradle.listenUpJvmTarget
import com.calypsan.listenup.gradle.grantNativeAccess
import com.calypsan.listenup.gradle.useStrictKotestEquality
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.ReturnValueCheckerMode

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("listenup.detekt")
}

kotlin {
    jvmToolchain(listenUpJdk)

    // The same return-value policy as listenup.kmp.compiler.
    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    returnValueCheckerMode.set(ReturnValueCheckerMode.Full)

    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    returnValueCheckerModeForTests.set(ReturnValueCheckerMode.Check)
    compilerOptions {
        jvmTarget.set(listenUpJvmTarget)
        freeCompilerArgs.addAll(LISTENUP_FREE_COMPILER_ARGS)
        allWarningsAsErrors.set(true)
    }
}

// Every JVM test task: Kotest's shouldBe is plain equals (KotestEquality.kt), and native libraries
// load without a warning (NativeAccess.kt).
tasks.withType<Test>().configureEach {
    useStrictKotestEquality()
    grantNativeAccess()
}
