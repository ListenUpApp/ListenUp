package com.calypsan.listenup.client.data.sync.testing

import com.calypsan.listenup.server.sync.FirehoseSuppressed
import kotlinx.coroutines.withContext

/** Runs [write] on the server without telling the devices, as when one of them hasn't heard of it yet. */
internal suspend fun <T> unheard(write: suspend () -> T): T = withContext(FirehoseSuppressed) { write() }
