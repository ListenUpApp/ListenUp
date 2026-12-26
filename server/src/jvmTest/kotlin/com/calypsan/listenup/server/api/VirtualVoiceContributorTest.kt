package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.error.ContributorError
import com.calypsan.listenup.api.metadata.BookField
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.server.db.UserRoleColumn
import com.calypsan.listenup.server.sync.withCapturedFrames
import com.calypsan.listenup.server.testing.NarrationRig
import com.calypsan.listenup.server.testing.isEditedByHand
import com.calypsan.listenup.server.testing.memberPrincipal
import com.calypsan.listenup.server.testing.narratorNames
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.shouldBeDeniedPermission
import com.calypsan.listenup.server.testing.shouldPassThePermissionGate
import com.calypsan.listenup.server.testing.shouldSucceed
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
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
                    rig.contributorService.countVirtualVoiceBooks(voice).shouldSucceed() shouldBe 2

                    val marked = withCapturedFrames { rig.contributorService.markVirtualVoiceBooks(voice) }.shouldSucceed()

                    marked.value shouldBe 2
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

        test("stays when it is credited as an author somewhere") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    rig.store("b1", authors = [VOICE], narrators = [VOICE])
                    val voice = rig.idOf(VOICE)

                    rig.contributorService.markVirtualVoiceBooks(voice).shouldSucceed() shouldBe 1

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

        test("a deleted book is neither counted nor changed") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    rig.store("gone", narrators = [VOICE])
                    rig.store("here", narrators = [VOICE])
                    rig.books.softDelete(BookId("gone")).shouldSucceed()

                    rig.contributorService.countVirtualVoiceBooks(rig.idOf(VOICE)).shouldSucceed() shouldBe 1
                }
            }
        }

        test("a person's books can't be marked this way") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    rig.store("b1", narrators = ["Nora Vale"])
                    val person = rig.idOf("Nora Vale")

                    rig.contributorService.countVirtualVoiceBooks(person).shouldSucceed() shouldBe 0
                    rig.contributorService
                        .markVirtualVoiceBooks(person)
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<ContributorError.NotFound>()
                    rig.book("b1").narratorNames shouldBe ["Nora Vale"]
                }
            }
        }

        test("both need Curate library, not Edit metadata") {
            withSqlDatabase {
                runTest {
                    val rig = NarrationRig(this@withSqlDatabase)
                    sql.seedTestUser("editor", UserRoleColumn.MEMBER, canEdit = true, canCurateLibrary = false)
                    sql.seedTestUser("curator", UserRoleColumn.MEMBER, canEdit = false, canCurateLibrary = true)
                    rig.store("b1", narrators = [VOICE])
                    val voice = rig.idOf(VOICE)
                    val editor = rig.contributorService.copyWith(memberPrincipal("editor"))
                    val curator = rig.contributorService.copyWith(memberPrincipal("curator"))

                    editor.countVirtualVoiceBooks(voice).shouldBeDeniedPermission()
                    editor.markVirtualVoiceBooks(voice).shouldBeDeniedPermission()
                    curator.countVirtualVoiceBooks(voice).shouldPassThePermissionGate()
                    curator.markVirtualVoiceBooks(voice).shouldPassThePermissionGate()
                }
            }
        }
    })
