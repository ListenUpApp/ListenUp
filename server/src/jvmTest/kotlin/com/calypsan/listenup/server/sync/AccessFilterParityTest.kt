package com.calypsan.listenup.server.sync

import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.sync.DomainDigest
import com.calypsan.listenup.api.sync.TargetedMatch
import com.calypsan.listenup.server.api.BookAccessPolicy
import com.calypsan.listenup.server.auth.isAdmin
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.security.MessageDigest
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

private const val PAGE_LIMIT = 5
private const val ID_BATCH = 20
private const val RANDOM_WORLDS = 3
private val MEMBERS = ACCESS_WORLD_USERS - "admin"

/**
 * Every access-filtered read, in every gated domain, for every kind of member, against [AccessWorld]'s own
 * statement of who may see what. This is the test that stands between one member and another's private books:
 * the expected rows come from the seed, so a mistake in the SQL cannot hide in its own expectation.
 */
class AccessFilterParityTest :
    FunSpec({
        test("the seed covers every gated domain") {
            AccessWorld
                .handmade()
                .domains
                .map { it.name }
                .toSet() shouldBe ACCESS_FILTERS.keys
        }

        test("in every per-row gated domain some member sees a live row that another member does not") {
            for (domain in AccessWorld.handmade().domains.filter { it.name in perRowAccessGatedSyncDomains }) {
                val live = domain.rows.filterNot { it.deleted }
                withClue(domain.name) {
                    live.any { row -> MEMBERS.any(row.visibleTo) && !MEMBERS.all(row.visibleTo) } shouldBe true
                }
            }
        }

        test("each read returns exactly the rows the rule allows: one case per way of reaching a book") {
            assertParity(AccessWorld.handmade())
        }

        repeat(RANDOM_WORLDS) { seed ->
            test("each read returns exactly the rows the rule allows: random library $seed") {
                assertParity(AccessWorld.random(seed))
            }
        }
    })

private fun assertParity(world: AccessWorld) =
    withSqlDatabase {
        world.seed(this)
        val policy = BookAccessPolicy(sql, driver)
        val repositories = gatedRepositories()
        val callers =
            MEMBERS.map { it to UserRole.MEMBER } + listOf("admin" to UserRole.ADMIN, "admin" to UserRole.ROOT)
        runTest {
            for (domain in world.domains) {
                for ([userId, role] in callers) {
                    withClue("${domain.name} as $userId ($role)") {
                        GatedReads(repositories.getValue(domain.name), domain, userId, role, policy).assertMatchRule(world)
                    }
                }
            }
        }
    }

/** One caller's reads of one domain, beside what the seed says they should return. */
private class GatedReads<T : Any>(
    private val repo: SyncableRepo<T>,
    private val domain: GatedDomain,
    private val userId: String,
    role: UserRole,
    policy: BookAccessPolicy,
) {
    private val filter = accessFilterFor(domain.name, userId, role) { policy }
    private val rowIdByRevision = domain.rows.associate { it.revision to it.id }

    /** Every deletion reaches every caller, so each device can drop what it still holds. */
    private val deliverable =
        domain.rows
            .filter { role.isAdmin() || it.deleted || it.visibleTo(userId) }
            .sortedBy { it.revision }

    /**
     * What the digest counts. An admin's excludes deleted rows; a member's counts a deleted row whose book,
     * collection or home they can still see, because the per-row rule does not look at the row's own deletion.
     */
    private val digested =
        domain.rows
            .filter { if (role.isAdmin()) !it.deleted else it.visibleTo(userId) }
            .sortedBy { it.id }

    suspend fun assertMatchRule(world: AccessWorld) {
        assertPagedPull()
        assertDigest(cursor = Long.MAX_VALUE)
        assertDigest(cursor = domain.rows.size / 2L)
        val idBatches = (domain.rows.map { it.id } + "no-such-row").chunked(ID_BATCH)
        assertTargetedPull(TargetedMatch.ID, idBatches) { row, ids -> row.id in ids }
        assertTargetedPull(TargetedMatch.BOOK_ID, world.bookIds.eachThenAll()) { row, ids -> row.bookIds.any(ids::contains) }
        assertTargetedPull(TargetedMatch.COLLECTION_ID, world.collectionIds.eachThenAll()) { row, ids ->
            row.collectionId in ids
        }
    }

    private suspend fun assertPagedPull() {
        var cursor = 0L
        val delivered = mutableListOf<String>()
        do {
            val page = repo.pullSince(userId, cursor, PAGE_LIMIT, filter)
            val expected = deliverable.filter { it.revision > cursor }.take(PAGE_LIMIT)
            withClue("page after $cursor") {
                page.items.map(::rowIdOf) shouldBe expected.map { it.id }
                page.nextCursor shouldBe expected.lastOrNull()?.revision
                page.hasMore shouldBe (expected.size == PAGE_LIMIT)
            }
            delivered += page.items.map(::rowIdOf)
            cursor = page.nextCursor ?: cursor
        } while (page.hasMore)
        delivered shouldBe deliverable.map { it.id }
    }

    private suspend fun assertDigest(cursor: Long) {
        withClue("digest up to $cursor") {
            repo.digest(userId, cursor, filter) shouldBe digestOf(cursor, digested.filter { it.revision <= cursor })
        }
    }

    private suspend fun assertTargetedPull(
        match: TargetedMatch,
        requests: List<List<String>>,
        touches: (GatedRow, Set<String>) -> Boolean,
    ) {
        if (!match.isSupportedFor(domain.name)) return
        for (asked in requests) {
            withClue("$match in $asked") {
                val returned = repo.pullByIds(userId, match.column, asked, filter)
                val expected = deliverable.filter { touches(it, asked.toSet()) }
                returned.items.map(::rowIdOf).sorted() shouldBe expected.map { it.id }.sorted()
            }
        }
    }

    /** A tombstone is blanked on the wire, but its revision always survives and is unique within the domain. */
    private fun rowIdOf(item: T): String {
        val revision =
            Json
                .parseToJsonElement(repo.encodeItemAsJson(item))
                .jsonObject
                .getValue("revision")
                .jsonPrimitive
                .long
        return rowIdByRevision.getValue(revision)
    }
}

private fun List<String>.eachThenAll(): List<List<String>> = map { listOf(it) } + listOf(this)

/** The digest wire format, restated here so the expectation does not lean on the code under test. */
private fun digestOf(
    cursor: Long,
    rows: List<GatedRow>,
): DomainDigest {
    if (rows.isEmpty()) return DomainDigest(cursor = cursor, count = 0, hash = "")
    val lines = rows.joinToString(separator = "") { "${it.id}|${it.revision}\n" }
    val hash = MessageDigest.getInstance("SHA-256").digest(lines.toByteArray()).toHexString()
    return DomainDigest(cursor = cursor, count = rows.size, hash = "sha256:$hash")
}
