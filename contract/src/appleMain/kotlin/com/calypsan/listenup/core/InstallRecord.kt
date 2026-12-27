package com.calypsan.listenup.core

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSDictionary
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileProtectionCompleteUntilFirstUserAuthentication
import platform.Foundation.NSFileProtectionKey
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSSearchPathDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Foundation.dictionaryWithContentsOfFile
import platform.posix.ENOENT
import platform.posix.O_RDONLY
import platform.posix.close
import platform.posix.errno
import platform.posix.open

private val logger = KotlinLogging.logger {}

/** The flag every version before the marker file set in `NSUserDefaults`, and the only record they look for. */
internal const val LEGACY_INSTALL_FLAG = "com.calypsan.listenup.keychain_initialized"

/** Whether something is on disk. [Unreadable] is never to be taken for [Absent]. */
internal enum class Evidence { Present, Absent, Unreadable }

/** What the app's own container, which is deleted with the app, says about this install. */
internal interface InstallRecord {
    /** The marker [writeMarker] leaves. */
    fun marker(): Evidence

    /** The flag older versions left instead. */
    fun legacyFlag(): Evidence

    /** Leaves the marker. False when it could not be written, as before the first unlock since a restart. */
    fun writeMarker(): Boolean

    /** Sets the older versions' flag too: one of them, installed over this version, deletes the sign-in without it. */
    fun writeLegacyFlag()
}

/**
 * [InstallRecord] on disk.
 *
 * The marker is a file rather than an `NSUserDefaults` flag because defaults can't say "unreadable": before
 * the first unlock they simply read as empty (https://developer.apple.com/forums/thread/15685), and a process
 * launched then may go on reading them as empty after the unlock. Opening a protected file fails instead.
 * Its protection matches the Keychain items', so whenever they can be read it can be too. It sits in
 * Application Support because a backup carries both that directory and the Keychain items to a new phone,
 * where a marker left behind would get the restored sign-in deleted.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class FileInstallRecord(
    private val directory: String = keychainRecordsDirectory(),
    private val preferencesFile: String = preferencesFilePath(),
    private val defaultsFlag: () -> Boolean = { NSUserDefaults.standardUserDefaults.boolForKey(LEGACY_INSTALL_FLAG) },
    private val setDefaultsFlag: () -> Unit = {
        NSUserDefaults.standardUserDefaults.setBool(true, forKey = LEGACY_INSTALL_FLAG)
    },
) : InstallRecord {
    private val markerFile = "$directory/keychain-install-marker"

    override fun marker(): Evidence = evidenceOf(markerFile)

    /**
     * A flag that reads as unset is checked against the preferences file itself, since a process launched
     * before the first unlock may never see it through `NSUserDefaults`.
     */
    override fun legacyFlag(): Evidence {
        if (defaultsFlag()) return Evidence.Present
        val file = evidenceOf(preferencesFile)
        if (file != Evidence.Present) return file
        val preferences = NSDictionary.dictionaryWithContentsOfFile(preferencesFile) ?: return Evidence.Unreadable
        return if (preferences[LEGACY_INSTALL_FLAG] == true) Evidence.Present else Evidence.Absent
    }

    override fun writeMarker(): Boolean {
        val files = NSFileManager.defaultManager
        val written =
            files.createDirectoryAtPath(
                directory,
                withIntermediateDirectories = true,
                attributes = null,
                error = null,
            ) &&
                files.createFileAtPath(
                    markerFile,
                    contents = markerContents(),
                    attributes = mapOf(NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication),
                )
        if (!written) logger.warn { "Couldn't write the install marker" }
        return written && marker() == Evidence.Present
    }

    override fun writeLegacyFlag() = setDefaultsFlag()

    private fun markerContents(): NSData? =
        NSString.create(string = "This install's Keychain items are its own.\n").dataUsingEncoding(NSUTF8StringEncoding)
}

/** Opens the file, the one check that fails on a protected file that is there but locked. */
@OptIn(ExperimentalForeignApi::class)
internal fun evidenceOf(path: String): Evidence {
    val descriptor = open(path, O_RDONLY)
    if (descriptor < 0) return if (errno == ENOENT) Evidence.Absent else Evidence.Unreadable
    close(descriptor)
    return Evidence.Present
}

/** The folder [keychainRecordsDirectory] is in. */
internal expect val keychainRecordsSearchPath: NSSearchPathDirectory

/** Where this app keeps its records about the Keychain. Deleted with the app, and on iOS backed up with it. */
internal fun keychainRecordsDirectory(): String {
    val parent =
        NSSearchPathForDirectoriesInDomains(keychainRecordsSearchPath, NSUserDomainMask, expandTilde = true)
            .first() as String
    return "$parent/com.calypsan.listenup"
}

private fun preferencesFilePath(): String =
    "${NSHomeDirectory()}/Library/Preferences/${NSBundle.mainBundle.bundleIdentifier}.plist"
