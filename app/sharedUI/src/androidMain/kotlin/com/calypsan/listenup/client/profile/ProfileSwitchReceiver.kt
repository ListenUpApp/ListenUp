package com.calypsan.listenup.client.profile

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.calypsan.listenup.client.ListenUp
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.launch

private val logger = KotlinLogging.logger {}

/**
 * Switches profile from a computer, until there is a screen that does:
 * `adb shell am broadcast -n com.calypsan.listenup/com.calypsan.listenup.client.profile.ProfileSwitchReceiver --es id ben`,
 * or with no `id` for the device's first profile.
 *
 * Only `:app:androidApp`'s debug manifest declares it, and only the shell may send to it. Release builds have no entry
 * for it, so R8 strips it.
 */
class ProfileSwitchReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.applicationContext as ListenUp
        val id = intent.getStringExtra("id")
        val _ =
            app.processScope.launch {
                id?.let(app.profiles::add)
                val opened = app.profiles.switchTo(id)
                logger.info { "Switched to profile ${id ?: "first"}: $opened" }
            }
    }
}
