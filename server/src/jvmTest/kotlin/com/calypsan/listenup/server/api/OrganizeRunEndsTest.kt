package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.dto.organize.OrganizePreset
import com.calypsan.listenup.api.dto.organize.OrganizeRunEvent
import com.calypsan.listenup.api.dto.organize.OrganizeRunId
import com.calypsan.listenup.api.dto.organize.OrganizeSettingsDto
import com.calypsan.listenup.api.streaming.RpcEvent
import com.calypsan.listenup.server.auth.PrincipalProvider
import com.calypsan.listenup.server.auth.UserPrincipal
import com.calypsan.listenup.server.librarywrite.LibraryWriteBroker
import com.calypsan.listenup.server.librarywrite.SelfWriteRegistry
import com.calypsan.listenup.server.librarywrite.SqlLibraryRootProvider
import com.calypsan.listenup.server.librarywrite.WriteJournal
import com.calypsan.listenup.server.librarywrite.tempJournalDir
import com.calypsan.listenup.server.logging.ListenUpLoggerFactory
import com.calypsan.listenup.server.organize.MoveManifestExecutor
import com.calypsan.listenup.server.organize.OrganizePlanBuilder
import com.calypsan.listenup.server.organize.OrganizeRunState
import com.calypsan.listenup.server.organize.OrganizerSettingsStore
import com.calypsan.listenup.server.scanner.ScannedLibrary
import com.calypsan.listenup.server.scanner.audioLibrary
import com.calypsan.listenup.server.scanner.newBookRepository
import com.calypsan.listenup.server.scanner.scannedLibrary
import com.calypsan.listenup.server.services.LibraryLayoutLock
import com.calypsan.listenup.server.services.LibraryRegistry
import com.calypsan.listenup.server.settings.ServerSettingsRepository
import com.calypsan.listenup.server.testing.isBookPathUpdate
import com.calypsan.listenup.server.testing.shouldSucceed
import com.calypsan.listenup.server.testing.withHookedWrites
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.slf4j.event.Level

private val RUN_TIMEOUT = 20.seconds

/** An organize run ends whatever happens to it, so a screen showing it closes and the next run is accepted. */
class OrganizeRunEndsTest :
    FunSpec({
        val settings = OrganizeSettingsDto(preset = OrganizePreset.AUTHOR_TITLE)

        test("a book whose move throws counts as failed, and the books after it still move") {
            threeMisfiledBooks { rig ->
                rig.failFirst(String::isBookPathUpdate) { IllegalStateException("the database went away") }
                val capture = ListenUpLoggerFactory.installTestCapture()
                try {
                    val events = rig.eventsOf(rig.service.saveAndExecute(settings).shouldSucceed())

                    events.last() shouldBe OrganizeRunEvent.Completed(movedBooks = 2, failedBooks = 1)
                    events.filterIsInstance<OrganizeRunEvent.BookFailed>().single().completed shouldBe 1
                    capture.events
                        .single { it.level == Level.WARN && it.loggerName == OrganizeServiceImpl::class.qualifiedName }
                        .throwable
                        ?.message shouldBe "the database went away"
                } finally {
                    ListenUpLoggerFactory.removeTestCapture()
                }
                rig.shouldAcceptAnotherRun(settings)
            }
        }

        test("a run cut short reports what it moved, and every other planned book as failed") {
            threeMisfiledBooks { rig ->
                var updates = 0
                rig.failFirst({ it.isBookPathUpdate() && ++updates == 2 }) { NotImplementedError("not an Exception") }

                val events = rig.eventsOf(rig.service.saveAndExecute(settings).shouldSucceed())

                events.last() shouldBe OrganizeRunEvent.Completed(movedBooks = 1, failedBooks = 2)
                rig.shouldAcceptAnotherRun(settings)
            }
        }

        test("a run whose settings cannot be saved never starts, and the next one is accepted") {
            threeMisfiledBooks { rig ->
                rig.failFirst({ "server_settings" in it }) { IllegalStateException("the database went away") }

                shouldThrow<IllegalStateException> { rig.service.saveAndExecute(settings) }

                rig.service
                    .resumeRun()
                    .shouldSucceed()
                    .shouldBeNull()
                rig.shouldAcceptAnotherRun(settings)
            }
        }

        test("a caller who leaves while the settings are being saved does not leave the run behind") {
            threeMisfiledBooks { rig ->
                rig.failFirst({ "server_settings" in it }) { CancellationException("the caller left") }

                shouldThrow<CancellationException> { rig.service.saveAndExecute(settings) }

                rig.service
                    .resumeRun()
                    .shouldSucceed()
                    .shouldBeNull()
            }
        }

        test("a run stopped with the server moves no further book and reports none as failed") {
            threeMisfiledBooks { rig ->
                rig.beforeWrite = { if (it.isBookPathUpdate()) rig.scope.cancel() }

                val runId = rig.service.saveAndExecute(settings).shouldSucceed()
                withContext(Dispatchers.Default) {
                    withTimeout(RUN_TIMEOUT) {
                        rig.scope.coroutineContext.job
                            .join()
                    }
                }

                withClue("a run that was stopped has not ended, so it has told nobody that it did") {
                    rig.service.resumeRun().shouldSucceed() shouldBe runId
                }
                rig.library.books().count { it.rootRelPath.startsWith("Unknown Author/") } shouldBe 1
            }
        }
    })

/** An organize service over a scanned [library], with [beforeWrite] called ahead of each statement it writes. */
private class RunRig(
    val library: ScannedLibrary,
) {
    var beforeWrite: (String) -> Unit = {}
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> })
    val service = organizeService()

    /** Throws [failure] in place of the first write that [matches]. */
    fun failFirst(
        matches: (String) -> Boolean,
        failure: () -> Throwable,
    ) {
        var failed = false
        beforeWrite = { statement ->
            if (!failed && matches(statement)) {
                failed = true
                throw failure()
            }
        }
    }

    suspend fun eventsOf(runId: OrganizeRunId): List<OrganizeRunEvent> =
        withContext(Dispatchers.Default) {
            withTimeout(RUN_TIMEOUT) {
                service.observeRun(runId).toList().map { it.shouldBeInstanceOf<RpcEvent.Data<OrganizeRunEvent>>().value }
            }
        }

    suspend fun shouldAcceptAnotherRun(settings: OrganizeSettingsDto) {
        service.resumeRun().shouldSucceed().shouldBeNull()
        eventsOf(service.saveAndExecute(settings).shouldSucceed()).last().shouldBeInstanceOf<OrganizeRunEvent.Completed>()
    }

    private fun organizeService(): OrganizeServiceImpl {
        val databases = library.databases.withHookedWrites { beforeWrite(it) }
        val broker =
            LibraryWriteBroker(SelfWriteRegistry { 0L }, WriteJournal(tempJournalDir()), SqlLibraryRootProvider(databases.sql))
        return OrganizeServiceImpl(
            settingsStore = OrganizerSettingsStore(ServerSettingsRepository(databases.sql, default = RegistrationPolicy.CLOSED)),
            planBuilder = OrganizePlanBuilder(databases.sql),
            executor = MoveManifestExecutor(broker, databases.newBookRepository(), LibraryLayoutLock()),
            broker = broker,
            libraryRegistry = LibraryRegistry(databases.sql),
            sql = databases.sql,
            runState = OrganizeRunState(),
            runScope = scope,
            principal = PrincipalProvider { UserPrincipal(UserId("a1"), SessionId("s1"), UserRole.ADMIN) },
        )
    }
}

private fun threeMisfiledBooks(block: suspend (RunRig) -> Unit) =
    scannedLibrary(
        audioLibrary {
            audio("One/One.m4b", sizeBytes = 11)
            audio("Two/Two.m4b", sizeBytes = 12)
            audio("Three/Three.m4b", sizeBytes = 13)
        },
    ) {
        val rig = RunRig(this)
        try {
            block(rig)
        } finally {
            rig.scope.coroutineContext.job
                .cancelAndJoin()
        }
    }
