package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.core.error.ErrorBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Answers an edit the server refused because the user may not make it. An admin can take a permission away while the app
 * is open, and the app goes on offering what it allowed: the edit shows as made, is refused a moment later, and is put
 * back. So the user is told, in the server's words, and what they may do is asked for again, which takes the offer away
 * wherever a screen shows it.
 */
internal class PermissionRefusalWatcher(
    private val queue: PendingOperationQueue,
    private val userRepository: UserRepository,
    private val errorBus: ErrorBus,
    private val scope: CoroutineScope,
) {
    /** Begin watching. Called once at app start; the returned job lives as long as [scope]. */
    fun start(): Job =
        scope.launch {
            queue.observePermissionRefusals().collect { refusal ->
                errorBus.emit(refusal)
                val _ = userRepository.refreshCurrentUser()
            }
        }
}
