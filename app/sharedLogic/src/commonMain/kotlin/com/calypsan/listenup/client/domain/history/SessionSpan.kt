package com.calypsan.listenup.client.domain.history

import com.calypsan.listenup.api.dto.activity.ListenSpan

/** The stretch of listening a `listening_session` activity stands for: it is recorded as the stretch ends. */
internal fun sessionSpan(
    userId: String,
    bookId: String,
    endedAtMs: Long,
    durationMs: Long,
) = ListenSpan(userId = userId, bookId = bookId, startedAtMs = endedAtMs - durationMs, endedAtMs = endedAtMs)
