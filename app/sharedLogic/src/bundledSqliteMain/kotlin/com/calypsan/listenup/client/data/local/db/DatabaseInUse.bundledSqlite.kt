package com.calypsan.listenup.client.data.local.db

import androidx.room3.useReaderConnection

// Room has only the connections it just reads on refuse to write.
internal actual suspend fun ListenUpDatabase.readsApart(): Boolean =
    useReaderConnection { connection ->
        connection.usePrepared("PRAGMA query_only") { refusesWrites ->
            val _ = refusesWrites.step()
            refusesWrites.getLong(0) == 1L
        }
    }
