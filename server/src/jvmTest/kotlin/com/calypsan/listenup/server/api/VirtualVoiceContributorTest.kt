package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.error.ContributorError
import com.calypsan.listenup.api.metadata.BookField
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.streaming.RpcEvent
import com.calypsan.listenup.api.sync.SyncFrame
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.server.db.UserRoleColumn
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.sync.SyncStreamServiceImpl
import com.calypsan.listenup.server.sync.withCapturedFrames
import com.calypsan.listenup.server.testing.NarrationRig
import com.calypsan.listenup.server.testing.domainFrames
import com.calypsan.listenup.server.testing.isEditedByHand
import com.calypsan.listenup.server.testing.makeBooksVisibleTo
import com.calypsan.listenup.server.testing.memberPrincipal
import com.calypsan.listenup.server.testing.narratorNames
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.shouldBeDeniedPermission
import com.calypsan.listenup.server.testing.shouldPassThePermissionGate
import com.calypsan.listenup.server.testing.shouldSucceed
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.test.runTest

private const val VOICE = "Virtual Voice"

private suspend fun NarrationRig.idOf(name: String): ContributorId = contributors.resolveOrCreate(name, null)

/** What an administrator can do with the "Virtual Voice" contributor an earlier server made. */
class VirtualVoiceContributorTest :
    FunSpec({
        test("marks its books, keeps the people beside it, and deletes the contributor nobody needs") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    rig.store("alone", narrators = [VOICE])
                    rig.store("shared", narrators = ["Nora Vale", VOICE])
                    rig.store("other", narrators = ["Nora Vale"])
                    val voice = rig.idOf(VOICE)

                    val marked = withCapturedFrames { rig.contributorService.markVirtualVoiceBooks(voice) }.shouldSucceed()

                    // Both books and the contributor, for the app that asked: it must not wait for its next sync.
                    marked.frames.size shouldBe 3
                    rig.book("alone").run { narratedByAi to narratorNames } shouldBe (true to [])
                    rig.book("alone").isEditedByHand(BookField.NARRATORS) shouldBe true
                    rig.book("shared").run { narratedByAi to narratorNames } shouldBe (false to ["Nora Vale"])
                    rig.book("shared").isEditedByHand(BookField.NARRATORS) shouldBe true
                    rig
                        .book("other")
                        .fieldProvenance.keys
                        .shouldBeEmpty()
                    rig.contributors
                        .findById(voice.value)
                        ?.deletedAt
                        .shouldNotBeNull()
                }
            }
        }

        test("changes no book when its contributor can't be deleted") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    rig.store("b1", narrators = [VOICE])
                    val voice = rig.idOf(VOICE)
                    val _ =
                        driver.execute(
                            identifier = null,
                            sql =
                                "CREATE TRIGGER refuse_delete BEFORE UPDATE OF deleted_at ON contributors " +
                                    "WHEN NEW.deleted_at IS NOT NULL BEGIN SELECT RAISE(ABORT, 'refused'); END",
                            parameters = 0,
                        )

                    shouldThrowAny { rig.contributorService.markVirtualVoiceBooks(voice) }

                    rig.book("b1").run { narratedByAi to narratorNames } shouldBe (false to [VOICE])
                }
            }
        }

        test("stays when it is credited as an author somewhere") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    rig.store("b1", authors = [VOICE], narrators = [VOICE])
                    val voice = rig.idOf(VOICE)

                    rig.contributorService.markVirtualVoiceBooks(voice).shouldSucceed()

                    rig.book("b1").contributors.map { it.role } shouldBe ["author"]
                    rig.book("b1").narratedByAi shouldBe true
                    rig.contributors
                        .findById(voice.value)
                        .shouldNotBeNull()
                        .deletedAt
                        .shouldBeNull()
                }
            }
        }

        test("a deleted book is not changed") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    rig.store("gone", narrators = [VOICE])
                    rig.store("here", narrators = [VOICE])
                    rig.books.softDelete(BookId("gone")).shouldSucceed()

                    rig.contributorService.markVirtualVoiceBooks(rig.idOf(VOICE)).shouldSucceed()

                    rig.book("gone").narratedByAi shouldBe false
                    rig.book("here").narratedByAi shouldBe true
                }
            }
        }

        test("a person's books can't be marked this way") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    rig.store("b1", narrators = ["Nora Vale"])
                    val person = rig.idOf("Nora Vale")

                    rig.contributorService
                        .markVirtualVoiceBooks(person)
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<ContributorError.NotFound>()
                    rig.book("b1").narratorNames shouldBe ["Nora Vale"]
                }
            }
        }

        test("a member marks the books they can't see too, and nothing they get back says there were any") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    sql.seedTestUser("curator", UserRoleColumn.MEMBER, canEdit = false, canCurateLibrary = true)
                    rig.store("seen", narrators = [VOICE])
                    rig.store("hidden", narrators = [VOICE])
                    makeBooksVisibleTo("curator", "seen")
                    val voice = rig.idOf(VOICE)
                    val before = rig.book("hidden").revision
                    val curator = memberPrincipal("curator")

                    rig.contributorService
                        .copyWith(curator)
                        .markVirtualVoiceBooks(voice)
                        .shouldSucceed() shouldBe Unit

                    rig.book("seen").narratedByAi shouldBe true
                    rig.book("hidden").narratedByAi shouldBe true
                    val received =
                        SyncStreamServiceImpl(
                            bus = rig.bus,
                            registry = SyncRegistry(),
                            bookAccessPolicy = { BookAccessPolicy(sql, driver) },
                            principal = curator,
                        ).observeEvents(sinceRevision = before)
                            .mapNotNull { (it as? RpcEvent.Data<SyncFrame>)?.value }
                            .domainFrames()
                            .transformWhile { frame ->
                                emit(frame)
                                frame.domain != "contributors"
                            }.toList()
                    received.count { it.domain == "books" && "\"id\":\"seen\"" in it.json } shouldBe 1
                    received.none { "hidden" in it.json } shouldBe true
                }
            }
        }

        test("it needs Curate library, not Edit metadata") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    sql.seedTestUser("editor", UserRoleColumn.MEMBER, canEdit = true, canCurateLibrary = false)
                    sql.seedTestUser("curator", UserRoleColumn.MEMBER, canEdit = false, canCurateLibrary = true)
                    rig.store("b1", narrators = [VOICE])
                    val voice = rig.idOf(VOICE)
                    val editor = rig.contributorService.copyWith(memberPrincipal("editor"))
                    val curator = rig.contributorService.copyWith(memberPrincipal("curator"))

                    editor.markVirtualVoiceBooks(voice).shouldBeDeniedPermission()
                    curator.markVirtualVoiceBooks(voice).shouldPassThePermissionGate()
                }
            }
        }
    })
