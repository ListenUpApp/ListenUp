package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.update
import kotlinx.coroutines.Job

/**
 * The listener's word that they have finished a book, for as long as they can take it back. Once saved it is in their
 * statistics and has been passed on, where no Undo reaches it. So it is saved when they go on, and only once.
 *
 * It outlives the page that asked, and whatever plays next waits for it ([saveNow]), so that neither overwrites the
 * other's place. It is kept in memory only: an app that is killed has saved nothing, and asks again.
 */
internal class HeldFinish(
    private val places: PlaceGuard,
) {
    private val held = atomic<Held?>(null)

    /** Whether there is one that is not saved yet. */
    val isHeld: Boolean get() = held.value != null

    /** Keeps a finish of [bookId], which [save] saves. One kept from before is saved now. */
    fun hold(
        bookId: BookId,
        save: suspend () -> Unit,
    ) {
        val finish = Held { onSaved -> places.begin(bookId) { save().also { onSaved() } } }
        val _ = held.getAndSet(finish)?.save()
    }

    /** Drops it. False when there is none, or it is being saved already. */
    fun takeBack(): Boolean {
        val finish = held.value ?: return false
        return finish.takeBack().also { isBack -> if (isBack) forget(finish) }
    }

    /** Saves it, whatever becomes of the caller. */
    fun saveLater() {
        val _ = held.value?.save()
    }

    /** Saves it, and waits until that has landed. */
    suspend fun saveNow() {
        held.value?.save()?.join()
    }

    private fun forget(finish: Held) = held.update { if (it === finish) null else it }

    private enum class Stage { Kept, TakenBack, Saving }

    private inner class Held(
        begin: (onSaved: () -> Unit) -> Job,
    ) {
        private val stage = atomic(Stage.Kept)
        private val saving by lazy { begin { forget(this) } }

        fun takeBack(): Boolean = stage.compareAndSet(Stage.Kept, Stage.TakenBack)

        /** The one save there is, or null once it was taken back. */
        fun save(): Job? =
            if (stage.compareAndSet(Stage.Kept, Stage.Saving) || stage.value == Stage.Saving) saving else null
    }
}
