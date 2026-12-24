@file:OptIn(ExperimentalNativeApi::class, NativeRuntimeApi::class, KoinInternalApi::class)

package com.calypsan.listenup.client.di

import androidx.lifecycle.ViewModel
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.SyncCursorEntity
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.profile.ProfileId
import com.calypsan.listenup.client.domain.version.DefaultClientIdentity
import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import com.calypsan.listenup.core.SecureStorage
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.context.startKoin
import org.koin.core.definition.Kind
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.mp.KoinPlatform
import platform.Foundation.NSDate
import platform.Foundation.NSRunLoop
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.runUntilDate
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi

/** One process closes one person's graph and opens another's: the iOS half of `ProfileGraphCloseTest`. */
class IosProfileSwitchTest :
    FunSpec({
        val keychain = InMemorySecureStorage()
        val graphs = KoinProfileGraphs { startTestGraph(it, keychain) }
        val anna = ProfileHome.Own(ProfileId("switch-test-anna"))
        val ben = ProfileHome.Own(ProfileId("switch-test-ben"))

        test("a closed profile leaves nothing alive") {
            runBlocking { stillAlive(useAndClose(graphs, anna)) shouldBe [] }
        }

        test("each person's rows stay in their own file") {
            runBlocking {
                val _ = graphs.open(anna)
                database().syncCursorDao().setCursor(SyncCursorEntity("books", 42L))
                graphs.close()

                val _ = graphs.open(ben)
                database().syncCursorDao().getCursor("books") shouldBe null
                graphs.close()

                val _ = graphs.open(anna)
                database().syncCursorDao().getCursor("books") shouldBe 42L
                graphs.close()
            }
        }

        test("closing everything Swift was given clears each view model once") {
            val open = OpenViewModels()
            val closedByItsScreen = CountingViewModel()
            val stillOpen = CountingViewModel()
            open.add(closedByItsScreen)
            open.add(stillOpen)

            open.close(closedByItsScreen)
            open.closeAll()
            open.closeAll()

            closedByItsScreen.cleared shouldBe 1
            stillOpen.cleared shouldBe 1
        }
    })

private class CountingViewModel : ViewModel() {
    var cleared = 0
        private set

    override fun onCleared() {
        cleared++
    }
}

private fun database(): ListenUpDatabase = KoinPlatform.getKoin().get()

private fun startTestGraph(
    home: ProfileHome,
    keychain: SecureStorage,
) {
    startKoin {
        allowOverride(true)
        modules(
            iosModules(home) +
                module {
                    single<SecureStorage> { keychain }
                    // The test binary's main run loop doesn't turn, so the player's scope can't live on it here.
                    single(named(PLAYER_SCOPE)) { CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1)) }
                },
        )
    }
}

private suspend fun useAndClose(
    graphs: KoinProfileGraphs,
    home: ProfileHome,
): List<Pair<String, WeakReference<Any>>> {
    val _ = graphs.open(home)
    val made = everythingItMade()
    delay(200)
    graphs.close()
    return made
}

private fun everythingItMade(): List<Pair<String, WeakReference<Any>>> {
    val koin = KoinPlatform.getKoin()
    return koin.instanceRegistry.instances.values
        .map { it.beanDefinition }
        .filter { it.kind == Kind.Singleton }
        .distinct()
        .mapNotNull { definition ->
            runCatching { koin.get<Any>(definition.primaryType, definition.qualifier, null) }
                .getOrNull()
                ?.takeUnless { it.outlivesProfiles() }
                ?.let { "${definition.qualifier ?: ""}${it::class.simpleName}" to WeakReference(it) }
        }
}

/** The test's own keychain, constants, and Kotlin `object`s: alive whoever is listening. */
private fun Any.outlivesProfiles(): Boolean =
    this is SecureStorage || this is String || this is Boolean || this is Enum<*> || this === DefaultClientIdentity ||
        this is ProfileHome

private suspend fun stillAlive(made: List<Pair<String, WeakReference<Any>>>): List<String> {
    made.shouldNotBeEmpty()
    repeat(30) {
        // The system lets go of a cancelled network monitor on the main queue, which only turns here when asked to.
        NSRunLoop.mainRunLoop.runUntilDate(NSDate.dateWithTimeIntervalSinceNow(0.05))
        GC.collect()
        if (made.all { it.second.value == null }) return []
        delay(50)
    }
    return made.filter { it.second.value != null }.map { it.first }.sorted()
}
