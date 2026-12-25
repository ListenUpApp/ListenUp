package com.calypsan.listenup.client.data.profile

import kotlin.jvm.JvmInline

/** Names a profile on this device. It becomes a folder name and part of a storage key, so only letters, digits and dashes. */
@JvmInline
internal value class ProfileId(
    val value: String,
) {
    init {
        require(isProfileId(value)) { "A profile id is letters, digits and dashes" }
    }
}

internal fun isProfileId(name: String): Boolean =
    name.isNotEmpty() && name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }

/** Where one profile's database, files and sign-in are kept on this device. */
internal sealed interface ProfileHome {
    /**
     * Where the app kept everything before profiles existed. The first profile stays here for good, so an update
     * never has to move a library.
     */
    data object Original : ProfileHome

    /** A folder and a set of keys belonging to [id] alone. */
    data class Own(
        val id: ProfileId,
    ) : ProfileHome
}
