package com.calypsan.listenup.server.hardcover

import com.calypsan.listenup.api.error.HardcoverError
import com.calypsan.listenup.api.metadata.MetadataLocale
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.map
import com.calypsan.listenup.server.metadata.spi.BookCoreMeta
import com.calypsan.listenup.server.metadata.spi.BookFindSource
import com.calypsan.listenup.server.metadata.spi.BookCoreSource
import com.calypsan.listenup.server.metadata.spi.BookIdentity
import com.calypsan.listenup.server.metadata.spi.ContributorHitMeta
import com.calypsan.listenup.server.metadata.spi.ContributorMeta
import com.calypsan.listenup.server.metadata.spi.PersonAnswer
import com.calypsan.listenup.server.metadata.spi.PersonFindSource
import com.calypsan.listenup.server.metadata.spi.PersonLookup
import com.calypsan.listenup.server.metadata.spi.CoverMeta
import com.calypsan.listenup.server.metadata.spi.CoverSource
import com.calypsan.listenup.server.metadata.spi.FindAnswer
import com.calypsan.listenup.server.metadata.spi.FindAvailability
import com.calypsan.listenup.server.metadata.spi.FindLookup
import com.calypsan.listenup.server.metadata.spi.GenreKind
import com.calypsan.listenup.server.metadata.spi.GenreMeta
import com.calypsan.listenup.server.metadata.spi.GenreSource
import com.calypsan.listenup.server.metadata.spi.MetadataProviderId
import com.calypsan.listenup.server.metadata.spi.MoodSource
import com.calypsan.listenup.server.metadata.spi.SeriesMeta
import com.calypsan.listenup.server.metadata.spi.SeriesSource
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val MAX_MOODS = 6
private const val MIN_MOOD_VOTES = 3
private const val TOP_MOOD_SHARE_DIVISOR = 10
private const val MAX_GENRES = 5

/** The key a Hardcover author's profile is fetched by. */
const val HARDCOVER_AUTHOR_KEY_PREFIX = "hardcover:author:"

/** The selection key of a series only Hardcover knows (it rides `SeriesMeta.key`). */
const val HARDCOVER_SERIES_KEY_PREFIX = "hardcover:series:"

/**
 * Hardcover's community catalogue as a metadata source (#1542): it fills what Audible and Audnexus leave
 * empty — moods above all, then genres, and the series, description and author bio or photo where nothing
 * else has them. Routed last, so in composition it only ever fills gaps (see [MetadataProviderId.gapFillers]).
 * In Find (matching redesign PR 2) it also identifies books, in at most two calls — see [HardcoverFind].
 *
 * **Which book.** The edition a Review names (a `hardcover` ref on the identity); else an existing link for [BookIdentity.bookId], anyone's, a hand-picked one first; else the
 * [matcher] — the ASIN, the book's ISBN, then one confident title match. No confident book means no
 * Hardcover fields: it never guesses between Hardcover's duplicates.
 *
 * **Cost.** One lookup and one details call per book, remembered in [cache], however many fields ask. Every
 * call reads through [catalogToken] (the admin's API token first) and the shared [rateLimiter].
 *
 * **Off.** With the admin's "Hardcover metadata" switch off, or no token able to read, it asks nothing and
 * contributes nothing.
 */
class HardcoverMetadataSource(
    private val graphQl: HardcoverGraphQlClient,
    private val catalogToken: HardcoverCatalogToken,
    private val matcher: HardcoverBookMatcher,
    private val rateLimiter: HardcoverRateLimiter,
    private val links: HardcoverBookLinkStore,
    private val identities: HardcoverBookIdentities,
    private val sourceSettings: HardcoverSourceSettings,
    private val cache: HardcoverMetadataCache = HardcoverMetadataCache(),
) : BookCoreSource,
    SeriesSource,
    GenreSource,
    MoodSource,
    PersonFindSource,
    CoverSource,
    BookFindSource {
    override val id: MetadataProviderId = MetadataProviderId.HARDCOVER

    private val finder =
        HardcoverFind(
            graphQl = graphQl,
            catalogToken = catalogToken,
            rateLimiter = rateLimiter,
            links = links,
            sourceSettings = sourceSettings,
        )
    private val people = HardcoverPeople(graphQl, catalogToken, rateLimiter)

    /** Hardcover has profiles for narrators as well as authors — the one source that does. */

    override suspend fun personAvailability(): FindAvailability = finder.availability()

    override suspend fun findPeople(
        lookup: PersonLookup,
        locale: MetadataLocale,
    ): AppResult<PersonAnswer> = people.find(lookup)

    override suspend fun findAvailability(): FindAvailability = finder.availability()

    override suspend fun cacheDiscriminator(lookup: FindLookup): String? = finder.cacheDiscriminator(lookup)

    override suspend fun findBooks(
        lookup: FindLookup,
        locale: MetadataLocale,
    ): AppResult<FindAnswer> = finder.find(lookup)

    /** One book's lookup at a time, so parallel field fetches for one match share a single lookup. */
    private val lookups = Mutex()

    override suspend fun getBookCore(
        book: BookIdentity,
        locale: MetadataLocale,
        refresh: Boolean,
    ): AppResult<BookCoreMeta?> =
        details(book, refresh).map { found ->
            found?.description?.let { BookCoreMeta(description = it) }
        }

    override suspend fun getSeries(
        book: BookIdentity,
        locale: MetadataLocale,
    ): AppResult<List<SeriesMeta>?> =
        details(book).map { found ->
            found?.run {
                series
                    .map { entry ->
                        SeriesMeta(
                            key = HARDCOVER_SERIES_KEY_PREFIX + entry.seriesId,
                            title = entry.name,
                            sequence = entry.sequence,
                        )
                    }.ifEmpty { null }
            }
        }

    override suspend fun getGenres(
        book: BookIdentity,
        locale: MetadataLocale,
    ): AppResult<List<GenreMeta>?> =
        details(book).map { found ->
            found?.run {
                genres
                    .asSequence()
                    .sortedByDescending { it.count }
                    .take(MAX_GENRES)
                    .map { GenreMeta(it.name, GenreKind.GENRE) }
                    .toList()
                    .takeIf { it.isNotEmpty() }
            }
        }

    /** Hardcover's cover for the book (matching redesign PR 3), so Review can offer it as a tile. */
    override suspend fun searchCovers(
        book: BookIdentity,
        locale: MetadataLocale,
    ): AppResult<List<CoverMeta>> =
        details(book).map { found ->
            found?.imageUrl?.let { listOf(CoverMeta(url = it, sourceKey = found.hcBookId.toString())) }.orEmpty()
        }

    override suspend fun getMoods(
        book: BookIdentity,
        locale: MetadataLocale,
    ): AppResult<List<String>?> =
        details(book).map { found ->
            found?.run { wellSupportedMoods(moods).ifEmpty { null } }
        }

    override suspend fun searchContributors(
        name: String,
        locale: MetadataLocale,
    ): AppResult<List<ContributorHitMeta>> {
        if (name.isBlank() || !canRun()) return AppResult.Success(emptyList())
        val answer =
            catalogToken.read { token ->
                rateLimiter.await()
                graphQl.authorsNamed(token, name.trim())
            }
        return when (answer) {
            null -> {
                AppResult.Success(emptyList())
            }

            is HardcoverCall.Ok -> {
                AppResult.Success(
                    answer.value.map {
                        ContributorHitMeta(HARDCOVER_AUTHOR_KEY_PREFIX + it.id, it.name)
                    },
                )
            }

            HardcoverCall.Unauthorized,
            is HardcoverCall.MissingScope,
            is HardcoverCall.Throttled,
            is HardcoverCall.Failed,
            -> {
                failure(answer)
            }
        }
    }

    override suspend fun getContributor(
        key: String,
        locale: MetadataLocale,
        refresh: Boolean,
    ): AppResult<ContributorMeta?> {
        // The legacy key carries a prefix; a ref (matching) is the bare id.
        val authorId = key.removePrefix(HARDCOVER_AUTHOR_KEY_PREFIX).toLongOrNull()
        if (authorId == null || !canRun()) return AppResult.Success(null)
        val answer =
            catalogToken.read { token ->
                rateLimiter.await()
                graphQl.authorById(token, authorId)
            }
        return when (answer) {
            null -> {
                AppResult.Success(null)
            }

            is HardcoverCall.Ok -> {
                AppResult.Success(
                    answer.value?.let {
                        ContributorMeta(key = key, name = it.name, description = it.bio, imageUrl = it.imageUrl)
                    },
                )
            }

            HardcoverCall.Unauthorized,
            is HardcoverCall.MissingScope,
            is HardcoverCall.Throttled,
            is HardcoverCall.Failed,
            -> {
                failure(answer)
            }
        }
    }

    private suspend fun canRun(): Boolean = sourceSettings.metadataEnabled() && catalogToken.isAvailable()

    /** [book]'s Hardcover details, or `Success(null)` when the source is off or no book is confident. */
    private suspend fun details(
        book: BookIdentity,
        refresh: Boolean = false,
    ): AppResult<HardcoverBookDetails?> {
        if (!canRun()) return AppResult.Success(null)
        return lookups.withLock {
            val hcBookId =
                when (val resolved = resolve(book, refresh)) {
                    is Resolved.Found -> resolved.hcBookId
                    Resolved.NoBook -> return@withLock AppResult.Success(null)
                    is Resolved.Failed -> return@withLock failure(resolved.call)
                }
            if (!refresh) cache.details(hcBookId)?.let { return@withLock AppResult.Success(it) }
            val answer =
                catalogToken.read { token ->
                    rateLimiter.await()
                    graphQl.bookDetails(token, hcBookId)
                }
            when (answer) {
                null -> AppResult.Success(null)

                is HardcoverCall.Ok -> AppResult.Success(answer.value?.also { cache.rememberDetails(it) })

                HardcoverCall.Unauthorized,
                is HardcoverCall.MissingScope,
                is HardcoverCall.Throttled,
                is HardcoverCall.Failed,
                -> failure(answer)
            }
        }
    }

    private suspend fun resolve(
        book: BookIdentity,
        refresh: Boolean,
    ): Resolved {
        // A Review names the edition: its Hardcover ref is the book, with no link or matcher lookup.
        book
            .refFor(id)
            ?.id
            ?.toLongOrNull()
            ?.let { return Resolved.Found(it) }
        val key = "${book.bookId.orEmpty()}|${book.asin.orEmpty()}|${book.isbn.orEmpty()}"
        if (!refresh) {
            when (val known = cache.resolution(key)) {
                is HardcoverResolution.Book -> return Resolved.Found(known.hcBookId)
                HardcoverResolution.NoMatch -> return Resolved.NoBook
                null -> Unit
            }
        }
        book.bookId?.let { links.catalogBookFor(it) }?.let { linked ->
            cache.rememberResolution(key, HardcoverResolution.Book(linked))
            return Resolved.Found(linked)
        }
        val lookup = lookupIdentity(book)
        return when (val answer = catalogToken.read { token -> matcher.match(token, lookup) }) {
            null -> {
                Resolved.NoBook
            }

            is HardcoverCall.Ok -> {
                val resolution =
                    answer.value?.let { HardcoverResolution.Book(it.hcBookId) } ?: HardcoverResolution.NoMatch
                cache.rememberResolution(key, resolution)
                if (resolution is HardcoverResolution.Book) Resolved.Found(resolution.hcBookId) else Resolved.NoBook
            }

            HardcoverCall.Unauthorized,
            is HardcoverCall.MissingScope,
            is HardcoverCall.Throttled,
            is HardcoverCall.Failed,
            -> {
                Resolved.Failed(answer)
            }
        }
    }

    /**
     * What the matcher looks the book up by: the picked edition's ASIN, else the book's own; the book's
     * ISBN; and its own title and primary author (the matcher needs both for a title match).
     */
    private suspend fun lookupIdentity(book: BookIdentity): BookIdentity {
        val local = book.bookId?.let { identities.identityOf(it) }
        val title = local?.run { title.takeIf { it.isNotBlank() } } ?: book.title
        return BookIdentity(
            asin = book.asin ?: local?.asin,
            isbn = book.isbn ?: local?.isbn,
            title = title,
            primaryAuthor = (local?.primaryAuthor ?: book.primaryAuthor).takeIf { title.isNotBlank() },
        )
    }

    private fun failure(call: HardcoverCall<*>): AppResult.Failure =
        AppResult.Failure(HardcoverError.Unavailable(debugInfo = "hardcover metadata: ${call.describe()}"))

    private fun HardcoverCall<*>.describe(): String =
        when (this) {
            is HardcoverCall.Ok -> "ok"
            HardcoverCall.Unauthorized -> "token rejected"
            is HardcoverCall.MissingScope -> "missing scope ${scope.orEmpty()}"
            is HardcoverCall.Throttled -> "throttled"
            is HardcoverCall.Failed -> detail
        }

    /** One resolution's outcome for [details]: the book, none, or a failure to report. */
    private sealed interface Resolved {
        /** The book is Hardcover book [hcBookId]. */
        data class Found(
            val hcBookId: Long,
        ) : Resolved

        data object NoBook : Resolved

        /** Hardcover failed with [call]; reported as a provider failure. */
        data class Failed(
            val call: HardcoverCall<*>,
        ) : Resolved
    }
}

/**
 * The well-supported moods (#1542, deviation 16): each has at least [MIN_MOOD_VOTES] votes **and** at least a
 * tenth of the top mood's, most voted first, at most [MAX_MOODS], each capitalised ("adventurous" → "Adventurous").
 */
internal fun wellSupportedMoods(moods: List<HardcoverTag>): List<String> {
    val top = moods.maxOfOrNull { it.count } ?: return emptyList()
    return moods
        .asSequence()
        .filter { it.count >= MIN_MOOD_VOTES && it.count * TOP_MOOD_SHARE_DIVISOR >= top }
        .sortedByDescending { it.count }
        .take(MAX_MOODS)
        .map { mood -> mood.name.replaceFirstChar { it.uppercaseChar() } }
        .toList()
}
