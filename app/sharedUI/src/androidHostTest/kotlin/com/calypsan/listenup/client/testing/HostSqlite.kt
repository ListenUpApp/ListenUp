package com.calypsan.listenup.client.testing

import java.io.File
import kotlin.io.path.createTempDirectory

private const val PATH_PROPERTY = "androidx.sqlite.driver.bundled.path"
private const val NAME_PROPERTY = "androidx.sqlite.driver.bundled.name"

/**
 * Has the app's database driver load SQLite built for this machine, which the build unpacks.
 *
 * Robolectric runs tests in several class loaders, and Java lets only one of them load a given library file. So each
 * gets a copy: this object is made once in each.
 */
internal object HostSqlite {
    private val copy: File by lazy {
        val unpacked = File(checkNotNull(System.getProperty("listenup.hostSqlite")) { "Run through Gradle" })
        val library = unpacked.listFiles().orEmpty().single()
        val directory = createTempDirectory("host-sqlite").toFile().apply { deleteOnExit() }
        library.copyTo(File(directory, library.name)).apply { deleteOnExit() }
    }

    fun offer() {
        System.setProperty(PATH_PROPERTY, copy.parent)
        System.setProperty(NAME_PROPERTY, copy.name)
    }

    /** Other tests have no database, as before. */
    fun withdraw() {
        System.clearProperty(PATH_PROPERTY)
        System.clearProperty(NAME_PROPERTY)
    }
}
