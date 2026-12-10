import com.calypsan.listenup.gradle.LISTENUP_FREE_COMPILER_ARGS
import com.calypsan.listenup.gradle.useStrictKotestEquality
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmCompilerOptions
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("listenup.detekt")
    id("listenup.kmp.compiler")
}

// The JDK every module compiles with; pinned so a newer local or daemon JDK can't shift validation.
val pinnedJdk = 21

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

kotlin {
    // Pin compilation to JDK 21 so a newer local/daemon JDK can't shift validation.
    jvmToolchain(pinnedJdk)

    android {
        compileSdk {
            version =
                release(
                    libs
                        .findVersion("android-compileSdk")
                        .get()
                        .requiredVersion
                        .toInt(),
                ) {
                    minorApiLevel =
                        libs
                            .findVersion("android-compileSdk-minor")
                            .get()
                            .requiredVersion
                            .toInt()
                }
        }
        minSdk =
            libs
                .findVersion("android-minSdk")
                .get()
                .requiredVersion
                .toInt()

        // Android stays on JVM_17 bytecode.
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
            freeCompilerArgs.addAll(LISTENUP_FREE_COMPILER_ARGS)
        }

        // Common lint config. Per-module specifics (checkDependencies / disable) stay in the module.
        lint {
            warningsAsErrors = false
            abortOnError = true
            htmlReport = true
            xmlReport = true
        }
    }

    // JVM_21 on the JVM target(s) only (android is handled above; native/metadata ignore jvmTarget).
    // The compiler args themselves come from listenup.kmp.compiler.
    targets.configureEach {
        if (platformType == KotlinPlatformType.jvm) {
            compilations.configureEach {
                compileTaskProvider.configure {
                    compilerOptions {
                        if (this is KotlinJvmCompilerOptions) jvmTarget.set(JvmTarget.JVM_21)
                    }
                }
            }
        }
    }
}

// Kotest's shouldBe is plain equals in every JVM test task (see KotestEquality.kt).
tasks.withType<Test>().configureEach { useStrictKotestEquality() }
