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

/**
 * The profiles on this device and which one is open.
 *
 * Koin needs the answer before it starts, so this is a plain file in the device's folder, and every call blocks
 * briefly. It holds no secrets. Until a second profile is added there is no file at all.
 */
internal class ProfileRegistry(
    private val deviceDir: Path,
) {
    private val file = Path(deviceDir, FILE_NAME)

    /** The profile to open. The original home whenever the file is missing, unreadable or contradicts itself. */
    fun open(): ProfileHome = read().let { found -> found.open.takeIf { it in found.homes } ?: ProfileHome.Original }

    fun homes(): List<ProfileHome> = read().homes

    fun add(home: ProfileHome.Own) = update { if (home in it.homes) it else it.copy(homes = it.homes + home) }

    fun markOpen(home: ProfileHome) =
        update { profiles ->
            require(home in profiles.homes) { "Opening a profile this device doesn't list" }
            profiles.copy(open = home)
        }

    fun remove(home: ProfileHome.Own) =
        update { Profiles(open = if (it.open == home) ProfileHome.Original else it.open, homes = it.homes - home) }

    private fun read(): Profiles {
        if (!SystemFileSystem.exists(file)) return Profiles()
        return try {
            registryJson
                .decodeFromString<RegistryFile>(SystemFileSystem.source(file).buffered().use { it.readString() })
                .toProfiles()
        } catch (e: IllegalArgumentException) {
            // malformed JSON, or an id that can't be a folder name
            logger.error(e) { "The profile list can't be read; opening the first profile" }
            SystemFileSystem.atomicMove(file, Path(deviceDir, "$FILE_NAME.unreadable"))
            Profiles()
        }
    }

    /** Written beside the old file and moved over it, so a kill leaves one or the other, never half. */
    private fun update(change: (Profiles) -> Profiles) {
        val next = Path(deviceDir, "$FILE_NAME.next")
        val text = registryJson.encodeToString(change(read()).toFile())
        SystemFileSystem.sink(next).buffered().use { it.writeString(text) }
        SystemFileSystem.atomicMove(next, file)
    }
}

private data class Profiles(
    val open: ProfileHome = ProfileHome.Original,
    val homes: List<ProfileHome> = [ProfileHome.Original],
)

@Serializable
private data class RegistryFile(
    @SerialName("open") val open: String? = null,
    @SerialName("profiles") val profiles: List<RegistryEntry>,
)

/** One listed profile. A null [id] is the original home. */
@Serializable
private data class RegistryEntry(
    @SerialName("id") val id: String?,
)

private fun RegistryFile.toProfiles() = Profiles(open = homeOf(open), homes = profiles.map { homeOf(it.id) })

private fun Profiles.toFile() = RegistryFile(open = open.key, profiles = homes.map { RegistryEntry(it.key) })

private fun homeOf(id: String?): ProfileHome = id?.let { ProfileHome.Own(ProfileId(it)) } ?: ProfileHome.Original

private val ProfileHome.key: String?
    get() =
        when (this) {
            ProfileHome.Original -> null
            is ProfileHome.Own -> id.value
        }
