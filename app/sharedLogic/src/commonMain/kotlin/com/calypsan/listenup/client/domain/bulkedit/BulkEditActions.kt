package com.calypsan.listenup.client.domain.bulkedit

import com.calypsan.listenup.api.dto.BookContributorInput
import com.calypsan.listenup.api.dto.BookGenreInput
import com.calypsan.listenup.api.dto.BookMutation
import com.calypsan.listenup.api.dto.BookSeriesInput
import com.calypsan.listenup.api.dto.BookUpdate
import com.calypsan.listenup.api.dto.ContributorRole
import com.calypsan.listenup.client.domain.model.BookDetail
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.GenreId
import com.calypsan.listenup.core.SeriesId

/**
 * Turns the user's instructions into the concrete work one book needs — and nothing more.
 *
 * Pure, so the preview the user approves and the changes that get applied are computed by the same
 * code from the same inputs. There is no second path that could disagree with the count on screen.
 *
 * Returns an **empty list when the book already satisfies every instruction**. That is not
 * tidiness: without it, forty selected books produce forty mutations, forty outbox rows and forty
 * sync frames to every other device, most of which change nothing.
 */
internal fun List<BulkEdit>.actionsFor(book: BookDetail): List<BulkAction> =
    buildList {
        scalarUpdate(book)?.let { add(BulkAction.Mutate(it)) }
        seriesMutation(book)?.let { add(BulkAction.Mutate(it)) }
        contributorMutation(book)?.let { add(BulkAction.Mutate(it)) }
        genreMutation(book)?.let { add(BulkAction.Mutate(it)) }
        addAll(tagActions(book))
        addAll(moodActions(book))
    }

/**
 * The form a name is compared in, never the form it is stored in.
 *
 * Series names and contributor roles are free text on both sides of the comparison, and the server
 * stores them verbatim. Comparing them raw means "Author" against a book already credited "author"
 * survives the dedupe — and since the junction key is `(book, contributor, role)`, that persists a
 * *second* credit for the same person rather than merely wasting a write.
 *
 * Tag and mood names use it for the comparison only. Lowercasing is right for deciding sameness and
 * wrong for the write, because the name is what a reader sees — see [tagActions].
 */
private fun String.dedupKey() = trim().lowercase()

/** A credit's identity: who, in what capacity. Both halves matter — an author is not a narrator. */
private fun BookContributorInput.key() = name.dedupKey() to role.dedupKey()

/**
 * Publisher, year and language folded into one patch.
 *
 * Merged rather than emitted separately because all three land in the same [BookMutation.Update] —
 * three instructions would otherwise become three outbox rows for one logical edit. Each field is
 * included only when it actually differs, so restating a value the book already has cannot count as
 * a change. Text is trimmed before both the comparison and the write, so surrounding space the user
 * never sees cannot make a no-op look like an edit.
 *
 * `lastOrNull` is the tie-break: a second `Set*` for the same field is the user correcting the first.
 */
private fun List<BulkEdit>.scalarUpdate(book: BookDetail): BookMutation.Update? {
    val publisher =
        filterIsInstance<BulkEdit.SetPublisher>()
            .lastOrNull()
            ?.run { publisher.trim().takeIf { it != book.publisher } }
    val year = filterIsInstance<BulkEdit.SetPublishYear>().lastOrNull()?.run { year.takeIf { it != book.publishYear } }
    val language =
        filterIsInstance<BulkEdit.SetLanguage>()
            .lastOrNull()
            ?.run { language.trim().takeIf { it != book.language } }

    if (publisher == null && year == null && language == null) return null
    return BookMutation.Update(
        BookUpdate(publisher = publisher, publishYear = year, language = language),
    )
}

/**
 * The book's existing series plus any new ones.
 *
 * `SetSeries` is a replace-set, so the union has to be built by hand: existing memberships are
 * converted back to inputs — keeping their positions — and only genuinely new names are appended.
 * Matching is by [dedupKey] because a series the user picked may not carry an id yet, and because a
 * difference of case or stray space is the same series to a reader.
 *
 * New memberships are emitted trimmed and with no position at all: sequence is per-book, and one
 * number across forty books would make them all "Book 1". The trim matters because [dedupKey] only
 * trims for the *comparison* — writing the padding through would mint a second series that reads
 * identically to the first and that no later dedupe can match. That normalisation is also what makes the first-wins
 * `distinctBy` harmless — two instructions naming the same series can no longer differ in anything
 * that survives.
 */
private fun List<BulkEdit>.seriesMutation(book: BookDetail): BookMutation.SetSeries? {
    val additions = filterIsInstance<BulkEdit.AddToSeries>().map { it.series }
    if (additions.isEmpty()) return null

    val existingNames = book.series.map { it.seriesName.dedupKey() }.toSet()
    val new =
        additions
            .filter { it.name.dedupKey() !in existingNames }
            .distinctBy { it.name.dedupKey() }
            .map { it.copy(name = it.name.trim(), position = null) }
    if (new.isEmpty()) return null

    val existing =
        book.series.map {
            BookSeriesInput(id = SeriesId(it.seriesId), name = it.seriesName, position = it.sequence)
        }
    return BookMutation.SetSeries(existing + new)
}

/**
 * The book's existing credits plus any new ones, renumbered.
 *
 * The wire shape is one row per (contributor, role) with an explicit position, while the domain
 * holds one row per contributor with a list of roles — so existing credits are flattened before the
 * new ones are appended. Positions are reassigned across the whole list because they must be
 * contiguous from zero for the server's ordering to be right.
 *
 * A genuinely-new credit is written trimmed, with its role canonicalised to the lowercase token the
 * single-book path emits, so the two never disagree about the junction key. The name is trimmed but
 * never lowercased — it is a proper noun, and the junction key is the contributor's id rather than
 * their name, so case carries no meaning the server needs. Existing credits are
 * re-emitted exactly as the book already holds them: this planner's job is to add, and rewriting a
 * role the library already stores — including one no [com.calypsan.listenup.api.dto.ContributorRole]
 * recognises — would be a removal wearing an addition's clothes.
 *
 * A narrator is not added to a book narrated by AI. Naming one would replace that answer, and adding
 * never removes; [withholdsNarratorFrom] is how the screen says so.
 */
private fun List<BulkEdit>.contributorMutation(book: BookDetail): BookMutation.SetContributors? {
    val additions =
        filterIsInstance<BulkEdit.AddContributors>()
            .flatMap { it.contributors }
            .filterNot { book.narratedByAi && it.isNarrator() }
    if (additions.isEmpty()) return null

    val existingKeys =
        book.allContributors.flatMap { c -> c.roles.map { role -> c.name.dedupKey() to role.dedupKey() } }.toSet()
    val new =
        additions
            .filterNot { it.key() in existingKeys }
            .distinctBy { it.key() }
            .map { it.copy(name = it.name.trim(), role = it.role.dedupKey()) }
    if (new.isEmpty()) return null

    val existing =
        book.allContributors.flatMap { c ->
            c.roles.map { role ->
                BookContributorInput(
                    id = ContributorId(c.id),
                    name = c.name,
                    role = role,
                    creditedAs = c.creditedAs,
                    position = 0,
                )
            }
        }
    return BookMutation.SetContributors(
        (existing + new).mapIndexed { index, input -> input.copy(position = index) },
    )
}

private fun BookContributorInput.isNarrator() = role.dedupKey() == ContributorRole.NARRATOR.apiValue

/** Whether this instruction names a narrator that [book] will not get, because AI narrates it. */
internal fun BulkEdit.withholdsNarratorFrom(book: BookDetail): Boolean =
    book.narratedByAi && this is BulkEdit.AddContributors && contributors.any { it.isNarrator() }

/** The book's existing genres plus any new ones. `SetGenres` replaces, so the union is built here. */
private fun List<BulkEdit>.genreMutation(book: BookDetail): BookMutation.SetGenres? {
    val additions = filterIsInstance<BulkEdit.AddGenres>().flatMap { it.genres }
    if (additions.isEmpty()) return null

    val existingIds = book.genres.map { it.id }.toSet()
    val new = additions.filter { it.genreId.value !in existingIds }.distinctBy { it.genreId.value }
    if (new.isEmpty()) return null

    val existing = book.genres.map { BookGenreInput(genreId = GenreId(it.id)) }
    return BookMutation.SetGenres(existing + new)
}

/**
 * One action per tag the book does not already carry.
 *
 * Unlike genres, `addTagToBook` is inherently additive, so there is no read-merge-write here — the
 * union is free and only the genuinely-new names need naming.
 *
 * A tag is matched against **both** spellings the book holds — its display name and its slug —
 * because a picker may hand over either, and matching only one would re-add a tag the book visibly
 * already has. What is *emitted*, though, is the display name trimmed and never lowercased: the
 * repository slugifies server-side, so lowercasing here would create `found family` where the user
 * typed `Found Family`. Same reasoning as the contributor name above.
 */
private fun List<BulkEdit>.tagActions(book: BookDetail): List<BulkAction.AddTag> {
    val existing = book.tags.flatMap { [it.name.dedupKey(), it.slug.dedupKey()] }.toSet()
    return asSequence()
        .filterIsInstance<BulkEdit.AddTags>()
        .flatMap { it.names }
        .map { it.trim() }
        .distinctBy { it.dedupKey() }
        .filter { it.dedupKey() !in existing }
        .map { BulkAction.AddTag(it) }
        .toList()
}

/** One action per mood the book does not already carry. Additive and name-carrying, like tags. */
private fun List<BulkEdit>.moodActions(book: BookDetail): List<BulkAction.AddMood> {
    val existing = book.moods.flatMap { [it.name.dedupKey(), it.slug.dedupKey()] }.toSet()
    return asSequence()
        .filterIsInstance<BulkEdit.AddMoods>()
        .flatMap { it.names }
        .map { it.trim() }
        .distinctBy { it.dedupKey() }
        .filter { it.dedupKey() !in existing }
        .map { BulkAction.AddMood(it) }
        .toList()
}
