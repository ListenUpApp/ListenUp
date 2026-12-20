package com.calypsan.listenup.core

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSData
import platform.Foundation.NSDataWritingAtomic
import platform.Foundation.NSDataWritingFileProtectionNone
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile

/** In [OwedDeletions], every account this app has. */
internal const val EVERY_ACCOUNT = "*"

/** The accounts that make up a sign-in, as `AuthSessionStore` names them. */
private val CREDENTIAL_ACCOUNTS = setOf("access_token", "refresh_token", "session_id", "user_id")

/**
 * The accounts whose Keychain items the app was told to delete and couldn't: a sign-out during an outage.
 * On disk, so that the sign-in is gone for the next launch too.
 *
 * Versions before this record don't know it, so after a downgrade the old sign-in is back, and one made there is
 * deleted by the next upgrade.
 */
internal interface OwedDeletions {
    /** Null when the record is there but can't be opened. */
    fun load(): Set<String>?

    /** Replaces the record. False when it could not be written. */
    fun store(accounts: Set<String>): Boolean
}

/**
 * [OwedDeletions] in a file. It is unprotected, because it is needed exactly while protected files may be
 * locked, and it holds only account names such as `refresh_token`, never a value.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class FileOwedDeletions(
    private val directory: String = keychainRecordsDirectory(),
) : OwedDeletions {
    private val file = "$directory/keychain-owed-deletions"

    /**
     * A damaged record is one that was made, so a sign-out is owed: it reads as [CREDENTIAL_ACCOUNTS] rather than
     * let the old sign-in return.
     */
    override fun load(): Set<String>? {
        if (evidenceOf(file) == Evidence.Absent) return emptySet()
        val contents = NSData.dataWithContentsOfFile(file) ?: return null
        val accounts =
            NSString
                .create(contents, NSUTF8StringEncoding)
                ?.toString()
                ?.lines()
                .orEmpty()
        val damaged = accounts.isEmpty() || accounts.any { it.isEmpty() || '\u0000' in it }
        return if (damaged) CREDENTIAL_ACCOUNTS else accounts.toSet()
    }

    /** With nothing owed the file goes, since deleting one works on a full disk and writing one doesn't. */
    override fun store(accounts: Set<String>): Boolean {
        if (accounts.isEmpty()) {
            val _ = NSFileManager.defaultManager.removeItemAtPath(file, error = null)
            return evidenceOf(file) == Evidence.Absent
        }
        val contents =
            NSString.create(string = accounts.joinToString("\n")).dataUsingEncoding(NSUTF8StringEncoding)
                ?: return false
        return NSFileManager.defaultManager.createDirectoryAtPath(
            directory,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        ) &&
            contents.writeToFile(file, NSDataWritingAtomic or NSDataWritingFileProtectionNone, error = null)
    }
}
