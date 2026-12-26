package com.calypsan.listenup.client.domain.model

/**
 * Complete data needed for the book edit screen.
 *
 * Returned by [LoadBookForEditUseCase] and used as the original state
 * for change detection in [UpdateBookUseCase].
 */
data class BookEditData(
    val bookId: String,
    val metadata: BookMetadata,
    val contributors: List<EditableContributor>,
    val series: List<EditableSeries>,
    val genres: List<EditableGenre>,
    val tags: List<EditableTag>,
    val moods: List<EditableMood> = [],
    val allGenres: List<EditableGenre>,
    val allTags: List<EditableTag>,
    val allMoods: List<EditableMood> = [],
    val coverPath: String?,
    val coverHash: String? = null,
    /** Whether the book is marked as read by an AI voice. */
    val narratedByAi: Boolean = false,
    /** Whether someone chose who reads it, rather than its files or a catalogue. */
    val narratorsEditedByHand: Boolean = false,
)

/**
 * Who a book credits: these people, without the narrators when an AI voice reads it. The editor keeps those on screen
 * until the book is saved, so that unticking brings them back.
 */
fun List<EditableContributor>.creditedWhen(narratedByAi: Boolean): List<EditableContributor> =
    if (!narratedByAi) {
        this
    } else {
        mapNotNull { person ->
            person.copy(roles = person.roles - ContributorRole.NARRATOR).takeIf { it.roles.isNotEmpty() }
        }
    }

/**
 * Book metadata fields that can be edited.
 *
 * Data class enables simple equality for change detection.
 * All fields are strings/primitives to match UI state directly.
 */
data class BookMetadata(
    val title: String,
    val sortTitle: String,
    val subtitle: String,
    val description: String,
    val publishYear: String,
    val publisher: String,
    val language: String?,
    val isbn: String,
    val asin: String,
    val abridged: Boolean,
    val addedAt: Long?,
)

/**
 * Request to update a book's editable fields.
 *
 * Passed to [UpdateBookUseCase] along with the original [BookEditData]
 * for change detection.
 */
data class BookUpdateRequest(
    val bookId: String,
    val metadata: BookMetadata,
    val contributors: List<EditableContributor>,
    val series: List<EditableSeries>,
    val genres: List<EditableGenre>,
    val tags: List<EditableTag>,
    val moods: List<EditableMood> = [],
    val pendingCover: PendingCover?,
    /** Whether an AI voice reads the book. The narrators among [contributors] are then left out of the save. */
    val narratedByAi: Boolean = false,
)

/**
 * Cover image data pending upload.
 *
 * Stored until save is confirmed, then committed to storage and uploaded.
 */
data class PendingCover(
    val data: ByteArray,
    val filename: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PendingCover) return false
        return data.contentEquals(other.data) && filename == other.filename
    }

    override fun hashCode(): Int = 31 * data.contentHashCode() + filename.hashCode()
}

/**
 * Type alias for original state used in change detection.
 */
typealias BookOriginalState = BookEditData
