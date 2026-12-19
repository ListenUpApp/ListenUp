package com.calypsan.listenup.core

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.KeyStore
import java.security.KeyStoreException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.cancellation.CancellationException

private val logger = KotlinLogging.logger {}

private const val KEYSTORE = "AndroidKeyStore"
private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"

/** The key every stored value is encrypted with. */
private const val MASTER_KEY_ALIAS = "listenup_master_key"

/**
 * A key that encrypts nothing: seeing it in a Keystore listing proves the listing was really answered
 * (see [AndroidSecureStorage.masterKeyIsProvenMissing]). It sorts after [MASTER_KEY_ALIAS] because
 * Keystore lists in alias order, in batches, and a batch that fails ends the listing early.
 */
private const val WITNESS_KEY_ALIAS = "listenup_witness_key"

/** Keystore operations are tried this many times before the Keystore is reported unavailable. */
private const val KEYSTORE_ATTEMPTS = 3

/** Backoff between Keystore tries — a pruned key reloads almost immediately. */
private const val KEYSTORE_RETRY_DELAY_MS = 20L

/** The only IV length Android Keystore's AES-GCM cipher produces or accepts. */
private const val GCM_IV_BYTES = 12
private const val GCM_TAG_BYTES = 16

/** The stored text is not something [AndroidSecureStorage] could have written, so no key will ever open it. */
private class UndecodableValueException(
    cause: Throwable? = null,
) : Exception("Stored value is not a length-prefixed IV and ciphertext", cause)

/** Bytes are stored, and the Keystore has confirmed that the key they were encrypted with no longer exists. */
private class MasterKeyMissingException : Exception("The key these values were encrypted with no longer exists")

/**
 * Modern Android implementation of SecureStorage using Android KeyStore directly.
 *
 * Features:
 * - Direct use of Android KeyStore API (no deprecated libraries)
 * - AES-256-GCM encryption for maximum security
 * - Hardware-backed keys on supported devices (Android 32+)
 * - StrongBox security module support when available
 * - All I/O operations on Dispatchers.IO
 *
 * A stored value counts as absent only when it is proven unreadable for good ([isPermanent]). Every
 * other failure means the Keystore is unavailable right now, because the platform reports an outage
 * through many exception types and callers delete credentials they are told are absent.
 *
 * @param context Android application context
 * @param ioDispatcher Dispatcher for the Keystore and preference I/O; tests may substitute their own.
 */
class AndroidSecureStorage(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : SecureStorage {
    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences("listenup_secure_prefs", Context.MODE_PRIVATE)
    }

    /** Makes "is there a key? then create one" a single step: two first saves must not each create one. */
    private val writeMutex = Mutex()

    /**
     * Loaded anew for every use. On Android 11 a loaded KeyStore is bound to one Keystore daemon connection
     * and never makes another, so a kept one would stay dead from the daemon's first restart on
     * (https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-11.0.0_r1/keystore/java/android/security/KeyStore.java).
     */
    private val keyStore: KeyStore
        get() = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    /**
     * The master key, or null when it is proven missing. Never creates one: creating a key replaces the
     * one under its alias, and with it every stored value.
     *
     * @throws KeyStoreException when the Keystore returned no key but can't confirm there is none.
     */
    private fun masterKeyOrNull(): SecretKey? {
        val key = keyStore.getKey(MASTER_KEY_ALIAS, null) as? SecretKey
        if (key == null && !masterKeyIsProvenMissing()) {
            throw KeyStoreException("Keystore returned no master key and can't confirm it is gone")
        }
        return key
    }

    /**
     * Whether the Keystore positively reports the master key gone.
     *
     * `getKey` returning null is not proof. On Android 11 an unreachable Keystore daemon reads as "no such
     * key", and as an empty listing too (`KeyStore.contains` and `KeyStore.list` in
     * https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-11.0.0_r1/keystore/java/android/security/KeyStore.java).
     * A listing that names the witness key was really answered, so the master key's absence from that same
     * listing is real. Creating the witness throws while the Keystore is out, which proves nothing either.
     */
    private fun masterKeyIsProvenMissing(): Boolean {
        if (WITNESS_KEY_ALIAS !in keyStore.aliases().toList()) {
            val _ = generateKey(WITNESS_KEY_ALIAS, strongBox = false)
        }
        val aliases = keyStore.aliases().toList()
        return WITNESS_KEY_ALIAS in aliases && MASTER_KEY_ALIAS !in aliases
    }

    /** Creates the master key, in StrongBox where the device has one. Replaces any key already there. */
    private fun createMasterKey(): SecretKey =
        try {
            generateKey(MASTER_KEY_ALIAS, strongBox = true)
        } catch (e: Exception) {
            logger.info(e) { "No StrongBox key; using the regular Keystore" }
            generateKey(MASTER_KEY_ALIAS, strongBox = false)
        }

    private fun generateKey(
        alias: String,
        strongBox: Boolean,
    ): SecretKey {
        val spec =
            KeyGenParameterSpec
                .Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .setIsStrongBoxBacked(strongBox)
                .build()
        return KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
            .apply { init(spec) }
            .generateKey()
    }

    private fun encrypt(plaintext: String): String {
        val cipher = encryptingCipher()
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))

        // [IV_LENGTH(1 byte)][IV][CIPHERTEXT]
        return Base64.encodeToString(byteArrayOf(iv.size.toByte()) + iv + ciphertext, Base64.NO_WRAP)
    }

    /**
     * A cipher ready to encrypt, creating the master key only when that can lose nothing: no value is
     * stored, the old key is proven missing, or the old key is invalidated for good. The last two are what
     * let someone whose key really is gone sign in again.
     */
    private fun encryptingCipher(): Cipher {
        val nothingStored = prefs.all.isEmpty()
        val key =
            if (nothingStored) {
                keyStore.getKey(MASTER_KEY_ALIAS, null) as? SecretKey
            } else {
                masterKeyOrNull()
            }
        return try {
            cipher(Cipher.ENCRYPT_MODE, key ?: createMasterKey())
        } catch (e: KeyPermanentlyInvalidatedException) {
            logger.warn(e) { "The master key is permanently invalidated; replacing it" }
            cipher(Cipher.ENCRYPT_MODE, createMasterKey())
        }
    }

    private fun cipher(
        mode: Int,
        key: SecretKey,
        spec: GCMParameterSpec? = null,
    ): Cipher = Cipher.getInstance(CIPHER_TRANSFORMATION).apply { init(mode, key, spec) }

    private fun decrypt(encrypted: String): String {
        val combined =
            try {
                Base64.decode(encrypted, Base64.NO_WRAP)
            } catch (e: IllegalArgumentException) {
                throw UndecodableValueException(e)
            }
        val ivEnd = 1 + GCM_IV_BYTES
        if (combined.size < ivEnd + GCM_TAG_BYTES || combined[0].toInt() != GCM_IV_BYTES) {
            throw UndecodableValueException()
        }

        val key = masterKeyOrNull() ?: throw MasterKeyMissingException()
        val iv = GCMParameterSpec(GCM_TAG_BYTES * Byte.SIZE_BITS, combined, 1, GCM_IV_BYTES)
        val plaintext = cipher(Cipher.DECRYPT_MODE, key, iv).doFinal(combined, ivEnd, combined.size - ivEnd)
        return String(plaintext, Charsets.UTF_8)
    }

    /**
     * True only when no retry, restart or reboot can make the value readable. Anything not listed is an
     * outage, including failures the platform calls non-transient: `KeyStoreException.isTransientFailure()`
     * is false for `SYSTEM_ERROR`, which is what an unreachable Keystore daemon reports
     * (https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-15.0.0_r1/keystore/java/android/security/KeyStoreException.java).
     *
     * Android 11 and 12 can report an invalidated key as a bare `UnrecoverableKeyException`, which looks the
     * same as an outage and is treated as one. Invalidation applies to keys bound to user authentication; this
     * one isn't.
     */
    private fun isPermanent(failure: Throwable): Boolean =
        generateSequence(failure) { it.cause }.any { cause ->
            cause is AEADBadTagException ||
                cause is KeyPermanentlyInvalidatedException ||
                cause is UndecodableValueException ||
                cause is MasterKeyMissingException
        }

    private suspend fun <T> retryingOutages(block: () -> T): T =
        retryOnTransient(
            maxAttempts = KEYSTORE_ATTEMPTS,
            isTransient = { !isPermanent(it) },
            onRetry = { _, _ -> delay(KEYSTORE_RETRY_DELAY_MS) },
        ) { block() }

    /** @throws SecureStorageUnavailableException when the Keystore is out; what was stored before is kept. */
    override suspend fun save(
        key: String,
        value: String,
    ) {
        withContext(ioDispatcher) {
            writeMutex.withLock {
                val encrypted =
                    try {
                        retryingOutages { encrypt(value) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        throw SecureStorageUnavailableException(key, e)
                    }
                prefs.edit().putString(key, encrypted).commitDurably("save '$key'")
            }
        }
    }

    /**
     * Folds a transient Keystore fault into `null` — the right answer for a preference or a URL,
     * whose callers can only shrug. Credentials go through [readCredential], which does not fold.
     */
    override suspend fun read(key: String): String? =
        try {
            readCredential(key)
        } catch (e: SecureStorageUnavailableException) {
            logger.warn(e) { "Keystore read for '$key' failed transiently; treated as unavailable" }
            null
        }

    override suspend fun readCredential(key: String): String? =
        withContext(ioDispatcher) {
            val encrypted = prefs.getString(key, null) ?: return@withContext null
            try {
                retryingOutages { decrypt(encrypted) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The bytes are on disk; only the Keystore is unavailable this instant. Saying "absent"
                // here is what turned a blip into a permanent sign-out: the refresh token read as
                // missing, the refresh reported SessionExpired, and the session lapsed with nothing to
                // ever re-read it.
                if (!isPermanent(e)) throw SecureStorageUnavailableException(key, e)
                logger.warn(e) { "The value stored for '$key' can never be decrypted; treated as absent" }
                null
            }
        }

    override suspend fun delete(key: String) {
        withContext(ioDispatcher) {
            prefs.edit().remove(key).commitDurably("delete '$key'")
        }
    }

    override suspend fun clear() {
        withContext(ioDispatcher) {
            prefs.edit().clear().commitDurably("clear")
        }
    }
}

/**
 * Write the edit through to disk before returning, rather than queueing it.
 *
 * [SecureStorage] promises that a completed `save` is stored, and callers depend on exactly that:
 * [com.calypsan.listenup.client.data.repository.AuthSessionStore] awaits the refresh-token write
 * before the rotated token is treated as persisted, so that a torn write leaves the *new* refresh
 * paired with the *old* access token — the recoverable direction. `apply()` breaks that promise: it
 * commits to the in-memory map and queues the disk write, so the suspend function returns before
 * the bytes are durable, and `CachingSecureStorage` then serves the value from a process-local
 * cache that makes the gap invisible. A kill that skips `QueuedWork.waitToFinish()` — crash,
 * low-memory kill, force-stop — loses the write while every in-process read still looks correct.
 *
 * That is not hypothetical: it stranded a user. The client rotated its refresh token, the server
 * committed the rotation, the process died before the queued write landed, and the retry 26 minutes
 * later presented the superseded token — which the server read as a replay and answered by revoking
 * the whole session family.
 *
 * `commit()` is synchronous and returns whether the write succeeded. Blocking is safe here because
 * every caller is already inside `withContext(ioDispatcher)`. A `false` return means the bytes did
 * not reach disk; we log rather than throw, because `save` is also used for non-credential flags
 * whose callers are not written to handle a failure, and a thrown credential write would be a wider
 * behavioural change than this fix intends. The log line is the honest signal — with on-device log
 * persistence it is now actually diagnosable.
 *
 * The durability property cannot be unit-tested: distinguishing `apply()` from `commit()` requires
 * killing the process without flushing queued work, and test SharedPreferences implementations
 * resolve both synchronously. It rests on the documented Android contract.
 */
private fun SharedPreferences.Editor.commitDurably(operation: String) {
    if (!commit()) {
        logger.error { "Secure storage $operation did not reach disk — credentials may be stale after a restart" }
    }
}

/**
 * Android factory function for creating SecureStorage instances.
 *
 * Note: This function is internal and should be called via Koin DI
 * which provides the Android application context.
 */
internal fun createAndroidSecureStorage(context: Context): SecureStorage = AndroidSecureStorage(context)
