package com.calypsan.listenup.core

import io.github.oshai.kotlinlogging.KotlinLogging
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess

private val logger = KotlinLogging.logger {}

/**
 * Makes an uninstall actually reset the app.
 *
 * Keychain items survive an uninstall, so a reinstall would resurrect the previous install's session. The
 * first launch of an install therefore deletes what it finds, and leaves a marker in the app's container,
 * which an uninstall does take with it, so that no later launch does.
 *
 * Deleting wrongly signs a listener out, so it happens only on proof: the Keychain answers, the marker is
 * not there, and neither is the flag older versions left. While the Keychain or the marker can't be
 * read, as when CarPlay launches the app before the first unlock since a restart, [settle] throws and is tried
 * again by the next storage call.
 *
 * Not thread-safe: [AppleSecureStorage] calls it under its lock.
 */
internal class FreshInstallCheck(
    private val keychain: Keychain,
    private val record: InstallRecord,
) {
    private var settled = false

    /** @throws SecurityException while it can't be told whose the Keychain items are. */
    fun settle() {
        if (settled) return

        val probe = keychain.probe()
        if (probe != errSecSuccess && probe != errSecItemNotFound) undecided("the Keychain answered $probe")

        when (record.marker()) {
            Evidence.Present -> Unit
            Evidence.Unreadable -> undecided("the install marker is unreadable")
            Evidence.Absent -> settleUnmarked(leftovers = probe == errSecSuccess)
        }
        settled = true
    }

    private fun settleUnmarked(leftovers: Boolean) {
        val legacyFlag = record.legacyFlag()
        when (legacyFlag) {
            // An install from before the marker. Its flag stays, so a marker that can't be written can wait.
            Evidence.Present -> {
                val _ = record.writeMarker()
                return
            }

            // Nothing says this install is new. Once the marker can be written, protected files are
            // available and waiting longer would not help, so the items are kept.
            Evidence.Unreadable -> {
                logger.warn { "The older install flag is unreadable; keeping the stored credentials" }
            }

            Evidence.Absent -> {
                if (leftovers) deleteLeftovers()
            }
        }
        // Without the marker the next launch would delete a sign-in made in this one.
        if (!record.writeMarker()) undecided("the install marker can't be written")
        // Only where it is known to be missing: preferences that could not be read are not written over.
        if (legacyFlag == Evidence.Absent) record.writeLegacyFlag()
    }

    private fun deleteLeftovers() {
        val status = keychain.deleteAll()
        if (status != errSecSuccess && status != errSecItemNotFound) {
            undecided("deleting a previous install's items answered $status")
        }
        logger.info { "Fresh install: deleted the Keychain items a previous install left" }
    }

    private fun undecided(reason: String): Nothing =
        throw SecurityException("Can't tell yet whether this is a fresh install: $reason")
}
