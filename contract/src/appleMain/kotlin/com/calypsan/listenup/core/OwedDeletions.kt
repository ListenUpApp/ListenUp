package com.calypsan.listenup.core

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSDataWritingAtomic
import platform.Foundation.NSDataWritingFileProtectionNone
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

/**
 * The accounts whose Keychain items the app was told to delete and couldn't: a sign-out during an outage.
 * On disk, so that the sign-in is gone for the next launch too.
 */
internal interface OwedDeletions {
    /** Null when the record is there but can't be read. */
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

    override fun load(): Set<String>? {
        if (evidenceOf(file) == Evidence.Absent) return emptySet()
        return NSString
            .stringWithContentsOfFile(file, NSUTF8StringEncoding, error = null)
            ?.lines()
            ?.filterTo(mutableSetOf()) { it.isNotEmpty() }
    }

    override fun store(accounts: Set<String>): Boolean {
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
