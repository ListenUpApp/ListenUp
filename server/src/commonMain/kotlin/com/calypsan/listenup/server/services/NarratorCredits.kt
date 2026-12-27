package com.calypsan.listenup.server.services

import com.calypsan.listenup.api.dto.BookContributorInput
import com.calypsan.listenup.api.dto.ContributorRole
import com.calypsan.listenup.api.sync.BookContributorPayload
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.domain.AiNarration

/**
 * Who reads a book, once a name standing for an AI voice is told apart from people: [people] in credit order, or AI.
 * Beside people the AI voice adds nothing, because a book is read by people or by AI, never both.
 */
internal data class Narration(
    val people: List<String>,
    val byAi: Boolean,
) {
    companion object {
        fun of(names: List<String>): Narration {
            val people = names.filterNot(AiNarration::isVirtualVoice)
            return Narration(people = people, byAi = people.isEmpty() && names.isNotEmpty())
        }
    }
}

/** Whether this credits a narrator. */
internal val BookContributorPayload.isNarrator: Boolean
    get() = ContributorRole.fromApiValue(role) == ContributorRole.NARRATOR

/** Whether this credits an AI voice as if it were a person. */
internal val BookContributorPayload.isVirtualVoiceNarrator: Boolean
    get() = isNarrator && (AiNarration.isVirtualVoice(name) || creditedAs?.let(AiNarration::isVirtualVoice) == true)

/** Whether this names an AI voice as the narrator without saying which contributor that is. */
internal val BookContributorInput.isUnresolvedVirtualVoice: Boolean
    get() =
        id == null &&
            ContributorRole.fromApiValue(role) == ContributorRole.NARRATOR &&
            AiNarration.isVirtualVoice(name)

/** This book with no narrator credited when AI reads it. */
internal fun BookSyncPayload.withoutNarratorsWhenAiReadsIt(): BookSyncPayload =
    if (narratedByAi && contributors.any { it.isNarrator }) {
        copy(contributors = contributors.filterNot { it.isNarrator })
    } else {
        this
    }

/**
 * This scanned book, whose files name an AI voice, with the credit [existing] already gives that voice. An older
 * server stored it as a contributor, and only somebody asking for it changes such a book: a scan that did would
 * change a whole library by itself. [voiceId] is the contributor the name stands for today, whatever they are
 * called now.
 */
internal fun BookSyncPayload.keepingStoredVirtualVoice(
    existing: BookSyncPayload?,
    voiceId: ContributorId?,
): BookSyncPayload {
    val stored = existing?.contributors.orEmpty().filter { it.isNarrator }
    val voices = stored.filter { it.isVirtualVoiceNarrator || it.id == voiceId?.value }
    if (voices.isEmpty()) return this
    val [scanned, others] = contributors.partition { it.isNarrator }
    val narrators = (scanned + voices).distinctBy { it.id }
    val sameNarrators = narrators.mapTo(mutableSetOf()) { it.id } == stored.mapTo(mutableSetOf()) { it.id }
    return copy(
        contributors = others + if (sameNarrators) stored else narrators,
        narratedByAi = false,
    )
}
