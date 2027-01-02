package com.calypsan.listenup.gradle

import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.file.ArchiveOperations
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.support.serviceOf
import org.gradle.kotlin.dsl.withType

/**
 * Gives the task `testAndroidHostTest` SQLite built for this machine, out of [jvmDriver]: the Android build of the
 * bundled driver has it for devices only. Unpacked, the library is the one file in the directory that the system property
 * `listenup.hostSqlite` names.
 */
fun Project.hostSqliteForAndroidTests(jvmDriver: Provider<MinimalExternalModuleDependency>) {
    val driver = configurations.create("hostSqlite") { isTransitive = false }
    dependencies.addProvider(driver.name, jvmDriver)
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
    val unpack =
        tasks.register("unpackHostSqlite", Sync::class.java) {
            from(driver.elements.map { jars -> jars.map { archives.zipTree(it) } }) {
                include("natives/${platform}_$processor/*")
                eachFile { path = name }
                includeEmptyDirs = false
            }
            into(layout.buildDirectory.dir("host-sqlite"))
        }
    tasks.withType<Test>().configureEach {
        if (name == "testAndroidHostTest") {
            dependsOn(unpack)
            systemProperty("listenup.hostSqlite", unpack.get().destinationDir.path)
        }
    }
}
