package com.calypsan.listenup.client.data.profile

import com.calypsan.listenup.core.SecureStorage

/**
 * The device's secure storage as one profile sees it: the device's keys as they are, and its own kept under its id.
 *
 * Callers go on using plain key names. [StoredKey] decides which kind each is.
 */
internal class ProfileSecureStorage(
    private val device: SecureStorage,
    private val home: ProfileHome,
) : SecureStorage {
    override suspend fun save(
        key: String,
        value: String,
    ) = device.save(storedName(key), value)

    override suspend fun read(key: String): String? = device.read(storedName(key))

    override suspend fun readCredential(key: String): String? = device.readCredential(storedName(key))

    override suspend fun delete(key: String) = device.delete(storedName(key))

    /** Clears this profile's keys and the device's. Other profiles keep theirs. */
    override suspend fun clear() = StoredKey.entries.forEach { delete(it.key) }

    private fun storedName(key: String): String =
        when (home) {
            ProfileHome.Original -> {
                key
            }

            is ProfileHome.Own -> {
                when (StoredKey.ownerOf(key)) {
                    KeyOwner.DEVICE -> key
                    KeyOwner.PROFILE -> "profile.${home.id.value}.$key"
                }
            }
        }
}
