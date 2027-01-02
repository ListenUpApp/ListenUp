package com.calypsan.listenup.client.data.profile

import com.calypsan.listenup.api.dto.image.ImageFrame
import com.calypsan.listenup.api.dto.image.validate
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.io.files.Path
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

private val logger = KotlinLogging.logger {}

/** Unknown keys are left alone, so a file written by a newer version still opens after a downgrade. */
private val registryJson = Json { ignoreUnknownKeys = true }

/** Who a profile belongs to, as the profile list shows them. */
@Serializable
internal data class ProfilePerson(
    @SerialName("userId") val userId: String,
    @SerialName("name") val name: String,
    @SerialName("email") val email: String,
)

/** The photo [ProfilePhotos] keeps for someone. */
@Serializable
internal data class KeptPhoto(
    /** Names its file: the SHA-256 of what is in it. */
    @SerialName("version") val version: String,
    /** How it sits in its circle; null is the centre crop. */
    @SerialName("frame") val frame: ImageFrame? = null,
)

/** One profile on this device. */
internal data class ListedProfile(
    val home: ProfileHome,
    /** Null until its owner has signed in and the profile has been closed once. */
    val person: ProfilePerson? = null,
    /** How many times in a row it would not open. */
    val failedOpens: Int = 0,
    /** Null while they show their initials. */
    val photo: KeptPhoto? = null,
)

/**
 * The profiles on this device, which one was open last, and whether the profile list is what to show.
 *
 * It is needed before Koin starts, so [kept] is read directly, and every call blocks briefly. It holds no secrets. Until
 * a second profile is added nothing is kept at all.
 */
internal class ProfileRegistry(
    private val deviceDir: Path,
    private val kept: KeptProfileList = ProfileListFile(deviceDir),
) {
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

    /** Whether [home]'s library is open, which took their PIN if they have one and others are here. */
    fun isOpen(home: ProfileHome): Boolean = read().let { !it.nobodyOpen && it.joining == null && it.last == home }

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

    /**
     * Takes [home] off the list, which is what to show from then on: whoever is left alone was here with others, and
     * mustn't open by themselves even if the app fails or stops right after this. The last one can't go: something must
     * be there to open.
     */
    fun remove(home: ProfileHome) =
        update { all ->
            val left = all.profiles.filterNot { it.home == home }
            require(left.isNotEmpty()) { "Removing the only profile on this device" }
            all.copy(profiles = left, nobodyOpen = true)
        }

    /** Forgets every profile and lists [home] alone, signed out. The server stays, as it does at any sign-out. */
    fun startAfresh(home: ProfileHome.Own) =
        update { Listing(last = home, profiles = [ListedProfile(home)], server = it.server) }

    fun rememberServer(server: KnownServer) = update { it.copy(server = server) }

    /** Says who lives in [home]. The photo of whoever was named before goes, unless they are the same person. */
    fun describe(
        home: ProfileHome,
        person: ProfilePerson?,
    ) = update { all ->
        all.change(home) { before ->
            before.copy(person = person, photo = before.photo.takeIf { before.person?.userId == person?.userId })
        }
    }

    fun keepPhoto(
        home: ProfileHome,
        photo: KeptPhoto?,
    ) = update { all -> all.change(home) { it.copy(photo = photo) } }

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
        // Gone with folders still here: the app stopped, or the disk was full, while a damaged one was being replaced.
        val text = kept.read() ?: return rebuilt()
        return try {
            registryJson.decodeFromString<RegistryFile>(text).toListing()
        } catch (e: IllegalArgumentException) {
            // malformed JSON, or an id that can't be a folder name
            logger.error(e) { "The profile list can't be read; rebuilding it from the folders" }
            kept.setAside()
            rebuilt().also(::write)
        }
    }

    /**
     * Everyone with a folder, still behind their PIN. Their names come back when each is next opened. Without any
     * folders the original one is alone, and opens by itself.
     */
    private fun rebuilt(): Listing {
        val folders = profileFolders(deviceDir).map(::ListedProfile)
        return Listing(profiles = [ListedProfile(ProfileHome.Original)] + folders, nobodyOpen = folders.isNotEmpty())
    }

    private fun update(change: (Listing) -> Listing) = write(change(read()))

    private fun write(listing: Listing) = kept.write(registryJson.encodeToString(listing.toFile()))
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
    /** A [KeptPhoto], read apart from the rest: a photo nobody can make sense of must not cost anyone the list. */
    @SerialName("photo") val photo: JsonElement? = null,
)

private val photoVersion = Regex("[0-9a-f]{64}")

private fun JsonElement.toKeptPhoto(): KeptPhoto? =
    try {
        registryJson
            .decodeFromJsonElement<KeptPhoto>(this)
            .takeIf { photoVersion.matches(it.version) && it.frame?.validate() == null }
    } catch (e: IllegalArgumentException) {
        logger.warn(e) { "A photo in the profile list can't be read" }
        null
    }

private fun RegistryFile.toListing(): Listing {
    val listed =
        profiles.map { entry ->
            ListedProfile(
                home = homeOf(entry.id),
                person = entry.person,
                failedOpens = entry.failedOpens,
                photo = entry.photo?.toKeptPhoto(),
            )
        }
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
        profiles =
            profiles.map { listed ->
                RegistryEntry(
                    id = listed.home.key,
                    person = listed.person,
                    failedOpens = listed.failedOpens,
                    photo = listed.photo?.let { registryJson.encodeToJsonElement(it) },
                )
            },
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
