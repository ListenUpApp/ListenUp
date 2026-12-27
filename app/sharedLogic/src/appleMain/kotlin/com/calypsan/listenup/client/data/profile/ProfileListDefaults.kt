package com.calypsan.listenup.client.data.profile

import platform.Foundation.NSUserDefaults

private const val KEY = "profiles"

/**
 * The profile list in the app's preferences, for a device whose files the system may delete.
 *
 * Losing the list there would leave everybody's sign-in behind with no way to reach it. It is a few hundred bytes for
 * each person, and tvOS keeps 500 KB of preferences.
 */
internal class ProfileListDefaults(
    private val defaults: NSUserDefaults = NSUserDefaults.standardUserDefaults,
) : KeptProfileList {
    override fun read(): String? = defaults.stringForKey(KEY)

    override fun write(text: String) = defaults.setObject(text, KEY)

    override fun setAside() {
        defaults.setObject(read(), "$KEY.unreadable")
        defaults.removeObjectForKey(KEY)
    }
}
