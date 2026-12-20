package com.calypsan.listenup.core

/**
 * Secure storage can't serve [key] right now — the Android Keystore is out, the iOS Keychain is
 * locked. On a read, a value may well be stored; on a write, nothing was changed. Distinct from
 * "nothing stored", which [SecureStorage.readCredential] reports as `null`.
 *
 * The distinction exists because the two demand opposite responses. An absent refresh token means
 * the session is over; an unreadable one means try again in a moment. Folding the second into the
 * first turned a storage blip into a permanent sign-out.
 */
class SecureStorageUnavailableException(
    val key: String,
    cause: Throwable? = null,
) : Exception("Secure storage is unavailable for '$key' right now", cause)
