package com.calypsan.listenup.core

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import platform.Security.errSecDuplicateItem
import platform.Security.errSecItemNotFound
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
 */
class AppleSecureStorage internal constructor(
    private val keychain: Keychain,
    record: InstallRecord,
) : SecureStorage {
    constructor() : this(SystemKeychain(KEYCHAIN_SERVICE), FileInstallRecord())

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
                if (status != errSecSuccess && status != errSecItemNotFound) {
                    throw SecurityException("Failed to delete from keychain: $status")
                }
            }
        }

    override suspend fun clear() =
        withContext(IODispatcher) {
            mutex.withLock {
                val status = keychain.deleteAll()
                if (status != errSecSuccess && status != errSecItemNotFound) {
                    throw SecurityException("Failed to clear keychain: $status")
                }
            }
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
