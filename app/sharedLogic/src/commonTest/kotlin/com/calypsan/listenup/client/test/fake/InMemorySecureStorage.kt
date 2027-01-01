package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.SecureStorageUnavailableException

/** Stateful in-memory [SecureStorage] so persistence round-trips are exercised, not mocked. */
internal class InMemorySecureStorage : SecureStorage {
    private val store = mutableMapOf<String, String>()

    /** True while the platform's keystore isn't answering: credentials can't be read, and don't look absent. */
    var isUnavailable = false

    /** The keys this store won't delete. */
    var undeletable = emptySet<String>()

    override suspend fun save(
        key: String,
        value: String,
    ) {
        store[key] = value
    }

    override suspend fun read(key: String): String? = store[key]

    override suspend fun readCredential(key: String): String? =
        if (isUnavailable) throw SecureStorageUnavailableException(key) else store[key]

    override suspend fun delete(key: String) {
        if (key in undeletable) throw SecureStorageUnavailableException(key)
        store.remove(key)
    }

    override suspend fun clear() {
        store.clear()
    }
}
