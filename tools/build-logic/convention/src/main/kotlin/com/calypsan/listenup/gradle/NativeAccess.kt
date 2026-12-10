package com.calypsan.listenup.gradle

import org.gradle.api.tasks.testing.Test

/**
 * Lets the test JVM load native libraries without a warning. The server's SQLite driver
 * (`sqlite-jdbc`) loads its native library through `System.load`, which JDK 24+ restricts
 * (JEP 472) and will block outright in a later release unless native access is granted.
 */
fun Test.grantNativeAccess() {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}
