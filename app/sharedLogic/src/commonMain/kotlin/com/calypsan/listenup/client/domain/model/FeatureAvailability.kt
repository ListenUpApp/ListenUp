package com.calypsan.listenup.client.domain.model

/**
 * Whether an option that needs something of the server can be used, and if not, what to tell the listener.
 *
 * An option that is not [Available] stays where it is, drawn as unavailable with the reason under it: it shows the
 * value it has, changes nothing, and explains itself when it is tapped.
 */
sealed interface FeatureAvailability {
    /** The connected server can do it. */
    data object Available : FeatureAvailability

    /**
     * The connected server is too old for it.
     *
     * @property neededVersion The first ListenUp version that can do it, or null for a feature with no release yet.
     * @property serverVersion The version the server runs.
     * @property isAdmin Whether this listener can update the server, rather than having to ask someone.
     */
    data class NeedsNewerServer(
        val neededVersion: String?,
        val serverVersion: String,
        val isAdmin: Boolean,
    ) : FeatureAvailability

    /** The server was never reached, so nobody knows yet what it can do. */
    data object ServerUnknown : FeatureAvailability
}

/** Whether the option can be used. */
val FeatureAvailability.isAvailable: Boolean
    get() = this is FeatureAvailability.Available
