package com.calypsan.listenup.client.di.e2e

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.images.StoragePaths
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.profile.ProfileId
import com.calypsan.listenup.client.device.DeviceInfoProvider
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.core.KoinApplication
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.definition.Kind
import org.koin.core.qualifier.named
import java.lang.ref.WeakReference
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/**
 * One process closes one person's graph and opens another's, over the real client, real database files and a real
 * server: nothing of the first is left alive, nothing of theirs is lost, and the second never sees it.
 */
class ProfileGraphCloseTest :
    FunSpec({
        val server = autoClose(ProfileServer())
        val device = autoClose(ProfileDevice())
        val elsewhere = autoClose(ProfileDevice())
        val anna = ProfileHome.Original
        val ben = ProfileHome.Own(ProfileId("ben"))

        beforeSpec {
            device.use(anna, server.url) {
                koin.get<AuthRepository>().setup(person("anna")).shouldBeInstanceOf<AppResult.Success<*>>()
                signIn("anna")
            }
            device.use(ben, server.url) {
                koin.get<AuthRepository>().register(person("ben")).shouldBeInstanceOf<AppResult.Success<*>>()
                signIn("ben")
            }
        }

        /** Waits until the server gives [name]'s tagline as [expected] to a device that has never seen this one. */
        suspend fun serverShouldHave(
            name: String,
            expected: String,
        ) = elsewhere.use(ProfileHome.Own(ProfileId("$name-${System.nanoTime()}")), server.url) {
            signIn(name)
            awaitSyncedTagline(expected)
        }

        test("each person comes back signed in, to their own things only") {
            device.use(anna, server.url) {
                comeBack()
                makeShelf("Annas secret")
                awaitShelf("Annas secret")
            }
            device.use(ben, server.url) {
                comeBack()
                makeShelf("Bens secret")
                awaitShelf("Bens secret")
                shelves() shouldNotContain "Annas secret"
            }
            device.use(anna, UNREACHABLE) {
                koin.get<AuthSession>().initializeAuthState()
                koin
                    .get<AuthSession>()
                    .authState.value
                    .shouldBeInstanceOf<AuthState.Authenticated>()
                shelves() shouldContain "Annas secret"
                shelves() shouldNotContain "Bens secret"
            }
        }

        test("an edit made just before the close reaches the server first") {
            device.use(anna, server.url) {
                comeBack()
                changeTagline("Said on the way out")
            }

            serverShouldHave("anna", "Said on the way out")
        }

        test("an edit made offline is kept through another person's turn, and goes out as its owner's") {
            val offline = device.open(anna, UNREACHABLE)
            offline.koin.get<AuthSession>().initializeAuthState()
            offline.changeTagline("Written on a train")
            measureTime { device.close(offline) } shouldBeLessThan 2.seconds

            device.use(ben, server.url) {
                comeBack()
                changeTagline("Bens own")
            }
            serverShouldHave("ben", "Bens own")

            device.use(anna, server.url) {
                comeBack()
                tagline() shouldBe "Written on a train"
            }
            serverShouldHave("anna", "Written on a train")
        }

        test("work in flight at the close writes nothing afterwards") {
            var writes = 0
            val job =
                device.use(anna, server.url) {
                    comeBack()
                    koin
                        .get<CoroutineScope>(named("appScope"))
                        .launch { while (true) changeTagline("late-${writes++}") }
                        .also { delay(300) }
                }
            job.isCompleted shouldBe true
            val atClose = writes

            device.use(ben, server.url) {
                comeBack()
                delay(500)
                writes shouldBe atClose
                tagline().orEmpty() shouldNotContain "late"
            }
        }

        test("nothing of a closed profile can still be reached") {
            stillAlive(useThen(device, anna, server.url) { device.close(it) }).shouldBeEmpty()
        }

        test("control: a graph that is only dropped stays alive, so the check above can fail") {
            stillAlive(useThen(device, anna, server.url) { it.close() }).shouldNotBeEmpty()
        }
    })

/** Opens [home], uses it, ends it with [end], and returns weak references to every object it made. */
private suspend fun useThen(
    device: ProfileDevice,
    home: ProfileHome,
    url: String,
    end: suspend (KoinApplication) -> Unit,
): List<Pair<String, WeakReference<Any>>> {
    val profile = device.open(home, url)
    profile.comeBack()
    val made = profile.everythingItMade()
    end(profile)
    return made
}

@OptIn(KoinInternalApi::class)
private fun KoinApplication.everythingItMade(): List<Pair<String, WeakReference<Any>>> =
    koin.instanceRegistry.instances.values
        .asSequence()
        .map { it.beanDefinition }
        .filter { it.kind == Kind.Singleton }
        .distinct()
        .mapNotNull { definition ->
            // Bindings only a platform can build are skipped; the graph tests cover those.
            runCatching { koin.get<Any>(definition.primaryType, definition.qualifier, null) }
                .getOrNull()
                ?.takeUnless { it.outlivesProfiles() }
                ?.let { made -> "${definition.qualifier ?: ""} ${made::class.simpleName.orEmpty()}" to WeakReference(made) }
        }.toList()

/** The device's own objects, constants, and Kotlin `object`s: alive whoever is listening. */
private fun Any.outlivesProfiles(): Boolean =
    this is NetworkMonitor || this is StoragePaths || this is DeviceInfoProvider || this is String || this is Boolean ||
        this::class.java.declaredFields.any { it.name == "INSTANCE" }

private suspend fun stillAlive(made: List<Pair<String, WeakReference<Any>>>): List<String> {
    made.shouldNotBeEmpty()
    repeat(30) {
        System.gc()
        if (made.all { [_, reference] -> reference.get() == null }) return []
        delay(100)
    }
    return made.filter { [_, reference] -> reference.get() != null }.map { it.first }.sorted()
}
