package com.calypsan.listenup.client.test.fake

import com.calypsan.listenup.core.SecureStorage

/** Stateful in-memory [SecureStorage] so persistence round-trips are exercised, not mocked. */
internal class InMemorySecureStorage : SecureStorage {
    private val store = mutableMapOf<String, String>()

    override suspend fun save(
        key: String,
        value: String,
    ) {
        store[key] = value
    }

    override suspend fun read(key: String): String? = store[key]

    override suspend fun delete(key: String) {
        store.remove(key)
    }

    override suspend fun clear() {
        store.clear()
    }
}
