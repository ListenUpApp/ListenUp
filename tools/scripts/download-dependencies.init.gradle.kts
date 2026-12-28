// Adds `downloadDependencies` to every module: downloads the external files of all its configurations, whatever
// platform they are for, and fails when one is missing. Run by .github/workflows/shared-dependencies.yml:
//
//   ./gradlew --init-script tools/scripts/download-dependencies.init.gradle.kts downloadDependencies \
//     --continue --no-configuration-cache
//
// `--write-verification-metadata` downloads the same files, but says nothing about the ones it could not get.

import org.gradle.api.artifacts.component.ModuleComponentIdentifier

allprojects {
    tasks.register("downloadDependencies") {
        notCompatibleWithConfigurationCache("resolves the configurations of its project while it runs")
        doLast {
            val failures = sortedSetOf<String>()
            // The shared C interop of native source sets (`appleMainCInterop`) fails on every machine: hardly any
            // library publishes one, and Kotlin itself asks for it leniently.
            val configurations =
                project.configurations.toList().filter { it.isCanBeResolved && !it.name.endsWith("CInterop") }
            configurations.forEach { configuration ->
                val artifacts =
                    configuration.incoming
                        .artifactView {
                            lenient(true)
                            componentFilter { it is ModuleComponentIdentifier }
                        }.artifacts
                artifacts.artifactFiles.files
                artifacts.failures.forEach { failures += "${configuration.name}: ${it.message}" }
            }
            if (failures.isNotEmpty()) {
                throw GradleException("Could not download everything:\n" + failures.joinToString("\n"))
            }
        }
    }
}
