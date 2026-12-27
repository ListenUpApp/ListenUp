package com.calypsan.listenup.client.data.profile

import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString

private const val FILE_NAME = "profiles.json"

/** Where [ProfileRegistry] keeps its list between launches. */
internal interface KeptProfileList {
    /** What was last written, or null when nothing was. */
    fun read(): String?

    /** Replaces the list whole: a kill halfway leaves the old one or the new one. */
    fun write(text: String)

    /** Puts a list nobody can read out of the way, still there for whoever looks into it. */
    fun setAside()
}

/** A plain file in the device's folder. */
internal class ProfileListFile(
    private val deviceDir: Path,
) : KeptProfileList {
    private val file = Path(deviceDir, FILE_NAME)

    override fun read(): String? =
        if (SystemFileSystem.exists(file)) SystemFileSystem.source(file).buffered().use { it.readString() } else null

    override fun write(text: String) {
        val next = Path(deviceDir, "$FILE_NAME.next")
        SystemFileSystem.sink(next).buffered().use { it.writeString(text) }
        SystemFileSystem.atomicMove(next, file)
    }

    override fun setAside() = SystemFileSystem.atomicMove(file, Path(deviceDir, "$FILE_NAME.unreadable"))
}
