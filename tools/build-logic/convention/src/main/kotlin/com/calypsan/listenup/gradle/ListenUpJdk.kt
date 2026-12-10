package com.calypsan.listenup.gradle

import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

/**
 * The JDK every JVM compilation builds with and targets: the catalog's `jdk` version, so moving to
 * a new JDK is one line in `gradle/libs.versions.toml`. Pinned so a newer local or daemon JDK
 * can't shift validation. Android bytecode is separate (`listenup.kmp.library`, `listenup.android.defaults`).
 */
val Project.listenUpJdk: Int
    get() =
        extensions
            .getByType(VersionCatalogsExtension::class.java)
            .named("libs")
            .findVersion("jdk")
            .get()
            .requiredVersion
            .toInt()

/** The bytecode level for [listenUpJdk]. */
val Project.listenUpJvmTarget: JvmTarget
    get() = JvmTarget.fromTarget(listenUpJdk.toString())
