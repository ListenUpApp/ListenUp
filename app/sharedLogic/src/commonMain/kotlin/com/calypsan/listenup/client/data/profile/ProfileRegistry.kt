package com.calypsan.listenup.client.data.profile

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val logger = KotlinLogging.logger {}

private const val FILE_NAME = "profiles.json"

/** Unknown keys are left alone, so a file written by a newer version still opens after a downgrade. */
private val registryJson = Json { ignoreUnknownKeys = true }

/** Who a profile belongs to, as the profile list shows them. */
@Serializable
internal data class ProfilePerson(
    @SerialName("userId") val userId: String,
    @SerialName("name") val name: String,
    @SerialName("email") val email: String,
)

/** One profile on this device. */
internal data class ListedProfile(
    val home: ProfileHome,
    /** Null until its owner has signed in and the profile has been closed once. */
    val person: ProfilePerson? = null,
    /** How many times in a row it would not open. */
    val failedOpens: Int = 0,
)

/**
 * The profiles on this device, which one was open last, and whether the profile list is what to show.
 *
 * It is needed before Koin starts, so this is a plain file in the device's folder, and every call blocks briefly. It
 * holds no secrets. Until a second profile is added there is no file at all.
 */
internal class ProfileRegistry(
    private val deviceDir: Path,
) {
    private val file = Path(deviceDir, FILE_NAME)

    /**
     * The profile a starting app opens by itself, or null when it shows the profile list instead: because several
     * people share the device, or because the app stopped while nobody's profile was open.
     *
     * @param alwaysAsks The device shows the list to one person too, once it knows who that is.
     */
    fun atStart(alwaysAsks: Boolean = false): ProfileHome? =
        read().let { found ->
            found.profiles
                .singleOrNull()
                ?.takeIf { !found.nobodyOpen && found.joining == null }
                ?.takeIf { !alwaysAsks || it.person == null }
                ?.home
        }

    /** The profile that was open last. The device's first when the file contradicts itself. */
    fun last(): ProfileHome = read().last

    fun profiles(): List<ListedProfile> = read().profiles

    /** The home of someone who was being added and never finished. */
    fun joining(): ProfileHome.Own? = read().joining

    /** The server of the library that was open last. */
    fun server(): KnownServer? = read().server

    /** Lists [home] last: people keep the order they were added in. */
    fun add(
        home: ProfileHome.Own,
        person: ProfilePerson? = null,
    ) = update { if (it.lists(home)) it else it.copy(profiles = it.profiles + ListedProfile(home, person)) }

    /** Puts [new] where [old] was, for someone whose profile had to be made again. */
    fun replace(
        old: ProfileHome,
        new: ProfileHome.Own,
        person: ProfilePerson,
    ) = update { all ->
        all.copy(profiles = all.profiles.map { if (it.home == old) ListedProfile(new, person) else it })
    }

    /** Takes [home] off the list. The last one can't go: something must be there to open. */
    fun remove(home: ProfileHome) =
        update { all ->
            val left = all.profiles.filterNot { it.home == home }
            require(left.isNotEmpty()) { "Removing the only profile on this device" }
            all.copy(profiles = left)
        }

    /** Forgets every profile and lists [home] alone, signed out. The server stays, as it does at any sign-out. */
    fun startAfresh(home: ProfileHome.Own) =
        update { Listing(last = home, profiles = [ListedProfile(home)], server = it.server) }

    fun rememberServer(server: KnownServer) = update { it.copy(server = server) }

    fun describe(
        home: ProfileHome,
        person: ProfilePerson?,
    ) = update { all -> all.change(home) { it.copy(person = person) } }

    /** [home]'s library is on screen. Ends an add, too. */
    fun markOpen(home: ProfileHome) =
        update { all ->
            require(all.lists(home)) { "Opening a profile this device doesn't list" }
            all.change(home) { it.copy(failedOpens = 0) }.copy(last = home, nobodyOpen = false, joining = null)
        }

    /** The profile list is on screen. Ends an add, too. */
    fun markNobodyOpen() = update { it.copy(nobodyOpen = true, joining = null) }

    /** Someone is being added in [home]. It isn't listed until they finish. */
    fun markJoining(home: ProfileHome.Own) = update { it.copy(nobodyOpen = true, joining = home) }

    fun countFailedOpen(home: ProfileHome) =
        update { all -> all.change(home) { it.copy(failedOpens = it.failedOpens + 1) } }

    private fun read(): Listing {
        if (!SystemFileSystem.exists(file)) return Listing()
        return try {
            registryJson
                .decodeFromString<RegistryFile>(SystemFileSystem.source(file).buffered().use { it.readString() })
                .toListing()
        } catch (e: IllegalArgumentException) {
            // malformed JSON, or an id that can't be a folder name
            logger.error(e) { "The profile list can't be read; rebuilding it from the folders" }
            SystemFileSystem.atomicMove(file, Path(deviceDir, "$FILE_NAME.unreadable"))
            rebuilt().also(::write)
        }
    }

    /** Everyone with a folder, still behind their PIN. Their names come back when each is next opened. */
    private fun rebuilt(): Listing {
        val folders = profileFolders(deviceDir).map(::ListedProfile)
        return Listing(profiles = [ListedProfile(ProfileHome.Original)] + folders, nobodyOpen = folders.isNotEmpty())
    }

    private fun update(change: (Listing) -> Listing) = write(change(read()))

    /** Written beside the old file and moved over it, so a kill leaves one or the other, never half. */
    private fun write(listing: Listing) {
        val next = Path(deviceDir, "$FILE_NAME.next")
        SystemFileSystem.sink(next).buffered().use { it.writeString(registryJson.encodeToString(listing.toFile())) }
        SystemFileSystem.atomicMove(next, file)
    }
}

private data class Listing(
    val last: ProfileHome = ProfileHome.Original,
    val profiles: List<ListedProfile> = [ListedProfile(ProfileHome.Original)],
    val nobodyOpen: Boolean = false,
    val joining: ProfileHome.Own? = null,
    val server: KnownServer? = null,
) {
    fun lists(home: ProfileHome) = profiles.any { it.home == home }

    fun change(
        home: ProfileHome,
        how: (ListedProfile) -> ListedProfile,
    ) = copy(profiles = profiles.map { if (it.home == home) how(it) else it })
}

@Serializable
private data class RegistryFile(
    @SerialName("open") val open: String? = null,
    @SerialName("profiles") val profiles: List<RegistryEntry>,
    @SerialName("nobodyOpen") val nobodyOpen: Boolean = false,
    @SerialName("joining") val joining: String? = null,
    @SerialName("server") val server: KnownServer? = null,
)

/** One listed profile. A null [id] is the original home. */
@Serializable
private data class RegistryEntry(
    @SerialName("id") val id: String?,
    @SerialName("person") val person: ProfilePerson? = null,
    @SerialName("failedOpens") val failedOpens: Int = 0,
)

private fun RegistryFile.toListing(): Listing {
    val listed = profiles.map { ListedProfile(homeOf(it.id), it.person, it.failedOpens) }
    require(listed.isNotEmpty()) { "A device with no profiles" }
    val named = homeOf(open)
    return Listing(
        last = named.takeIf { home -> listed.any { it.home == home } } ?: listed.first().home,
        profiles = listed,
        nobodyOpen = nobodyOpen,
        joining = joining?.let { ProfileHome.Own(ProfileId(it)) },
        server = server,
    )
}

private fun Listing.toFile() =
    RegistryFile(
        open = last.key,
        profiles = profiles.map { RegistryEntry(it.home.key, it.person, it.failedOpens) },
        nobodyOpen = nobodyOpen,
        joining = joining?.key,
        server = server,
    )

private fun homeOf(id: String?): ProfileHome = id?.let { ProfileHome.Own(ProfileId(it)) } ?: ProfileHome.Original

private val ProfileHome.key: String?
    get() =
        when (this) {
            ProfileHome.Original -> null
            is ProfileHome.Own -> id.value
        }
