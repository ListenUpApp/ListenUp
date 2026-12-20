package com.calypsan.listenup.core

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import platform.Security.errSecDuplicateItem
import platform.Security.errSecItemNotFound
import platform.Security.errSecNotAvailable
import platform.Security.errSecSuccess
import kotlin.time.TimeSource

private val logger = KotlinLogging.logger {}

private const val KEYCHAIN_SERVICE = "com.calypsan.listenup"

/**
 * iOS implementation of SecureStorage using Keychain Services.
 *
 * Features:
 * - Hardware-backed encryption via Secure Enclave (when available)
 * - Items accessible after first device unlock (kSecAttrAccessibleAfterFirstUnlock)
 * - Thread-safe operations via IODispatcher
 *
 * No read or save goes through until [FreshInstallCheck] has settled whose items the Keychain holds: a read
 * could otherwise return a previous install's session, and a saved sign-in be deleted as one.
 *
 * A [delete] or [clear] the Keychain refuses is remembered in [OwedDeletions] and carried out once it can be; until
 * then the items read as absent. Signing out must not leave a sign-in that returns at the next launch.
 */
class AppleSecureStorage internal constructor(
    private val keychain: Keychain,
    record: InstallRecord,
    private val owedDeletions: OwedDeletions,
) : SecureStorage {
    constructor() : this(SystemKeychain(KEYCHAIN_SERVICE), FileInstallRecord(), FileOwedDeletions())

    private val freshInstallCheck = FreshInstallCheck(keychain, record)

    /**
     * Serializes every Keychain operation. [save] takes more than one call, so two concurrent saves of
     * the same key could interleave, and startup fires several concurrent writes to the same keys
     * (e.g. `active_url`). The lock makes each save atomic; last writer wins.
     */
    private val mutex = Mutex()

    /** Updates in place rather than deleting first: a Keychain that refuses the write keeps the old value. */
    override suspend fun save(
        key: String,
        value: String,
    ) = withContext(IODispatcher) {
        mutex.withLock {
            settleInstall(key)
            // Written now, the new value would be deleted along with the old one.
            if (isOwed(key)) unavailable(key, "delete", errSecNotAvailable)
            val startMark = TimeSource.Monotonic.markNow()
            val status = write(key, value)
            logger.debug { "Keychain save completed: $key (${startMark.elapsedNow()}, status=$status)" }
            if (status != errSecSuccess) unavailable(key, "save", status)
        }
    }

    private fun write(
        key: String,
        value: String,
    ): Int {
        val updated = keychain.update(key, value)
        if (updated != errSecItemNotFound) return updated
        val added = keychain.add(key, value)
        if (added != errSecDuplicateItem) return added
        // Not there to update, yet in the way of an add: an item nothing can read, so nothing is lost.
        val _ = keychain.delete(key)
        return keychain.add(key, value)
    }

    override suspend fun read(key: String): String? =
        withContext(IODispatcher) {
            mutex.withLock {
                if (isOwed(key)) return@withLock null
                settleInstall(key)
                val (status, value) = keychain.read(key)
                when (status) {
                    errSecSuccess -> value

                    errSecItemNotFound -> null

                    // Stored but unreadable right now (a locked Keychain before first unlock, a
                    // transient Security-framework fault): typed, so a credential read never
                    // mistakes it for "absent" — see SecureStorage.readCredential.
                    else -> unavailable(key, "read", status)
                }
            }
        }

    override suspend fun delete(key: String) =
        withContext(IODispatcher) {
            mutex.withLock {
                val status = keychain.delete(key)
                if (!isGone(status) && !owe(key)) unavailable(key, "delete", status)
            }
        }

    override suspend fun clear() =
        withContext(IODispatcher) {
            mutex.withLock {
                val status = keychain.deleteAll()
                if (!isGone(status) && !owe(EVERY_ACCOUNT)) unavailable(EVERY_ACCOUNT, "clear", status)
            }
        }

    private fun isGone(deleteStatus: Int) = deleteStatus == errSecSuccess || deleteStatus == errSecItemNotFound

    /** Records that [account] is still to be deleted. False when that can't be recorded either. */
    private fun owe(account: String): Boolean {
        val owed = owedDeletions.load() ?: return false
        return owedDeletions.store(owed + account)
    }

    private fun isOwed(key: String): Boolean {
        val owed = settleDeletions(key)
        return key in owed || EVERY_ACCOUNT in owed
    }

    /** Carries out the deletions still owed and answers those that remain. [key] is whose call this is. */
    private fun settleDeletions(key: String): Set<String> {
        val owed =
            owedDeletions.load()
                ?: throw SecureStorageUnavailableException(key, SecurityException("The owed deletions are unreadable"))
        if (owed.isEmpty()) return owed
        val remaining =
            owed.filterNotTo(mutableSetOf()) { account ->
                isGone(if (account == EVERY_ACCOUNT) keychain.deleteAll() else keychain.delete(account))
            }
        // Until the record says otherwise the next launch deletes them again, so they are still owed.
        return if (remaining == owed || owedDeletions.store(remaining)) remaining else owed
    }

    private fun settleInstall(key: String) {
        try {
            freshInstallCheck.settle()
        } catch (e: SecurityException) {
            throw SecureStorageUnavailableException(key, e)
        }
    }

    private fun unavailable(
        key: String,
        operation: String,
        status: Int,
    ): Nothing = throw SecureStorageUnavailableException(key, SecurityException("Keychain $operation failed: $status"))
}

/**
 * Custom exception for iOS Keychain errors.
 */
class SecurityException(
    message: String,
) : Exception(message)
