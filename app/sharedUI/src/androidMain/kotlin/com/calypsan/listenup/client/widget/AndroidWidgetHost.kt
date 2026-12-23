package com.calypsan.listenup.client.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.update
import kotlin.time.Duration.Companion.minutes

/** How soon the system looks in on a widget that says "playing". */
private val CHECK_AFTER = 10.minutes

/** [WidgetHost] over the system's app widget, alarm and screen services. */
internal class AndroidWidgetHost(
    private val context: Context,
) : WidgetHost {
    final override val isPlaced: StateFlow<Boolean>
        field = MutableStateFlow(hasWidgets())

    final override val redraws: StateFlow<Int>
        field = MutableStateFlow(0)

    override val isScreenOn: Flow<Boolean> =
        callbackFlow {
            val power = context.getSystemService(PowerManager::class.java)
            val receiver =
                object : BroadcastReceiver() {
                    override fun onReceive(
                        context: Context,
                        intent: Intent,
                    ) {
                        val _ = trySend(intent.action == Intent.ACTION_SCREEN_ON)
                    }
                }
            val screen =
                IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }
            ContextCompat.registerReceiver(context, receiver, screen, ContextCompat.RECEIVER_NOT_EXPORTED)
            val _ = trySend(power.isInteractive)
            awaitClose { context.unregisterReceiver(receiver) }
        }.conflate()

    /** A widget was placed or removed, or the system asked for a fresh drawing. */
    fun onWidgetsChanged() {
        isPlaced.value = hasWidgets()
        redraws.update { it + 1 }
    }

    override suspend fun draw() = NowListeningWidget().updateAll(context)

    /**
     * The alarm doesn't wake the phone: with the screen off nobody sees the widget, and it goes off when the phone next
     * wakes. It outlives a crash, and the process it then starts draws the truth.
     */
    override fun watchOver(isPlaying: Boolean) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val check =
            PendingIntent.getBroadcast(
                context,
                0,
                WidgetCommand.Refresh.toIntent(context),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        if (isPlaying) {
            val at = SystemClock.elapsedRealtime() + CHECK_AFTER.inWholeMilliseconds
            alarms.set(AlarmManager.ELAPSED_REALTIME, at, check)
        } else {
            alarms.cancel(check)
        }
    }

    private fun hasWidgets(): Boolean {
        val widgets = AppWidgetManager.getInstance(context) ?: return false
        return widgets.getAppWidgetIds(ComponentName(context, NowListeningWidgetReceiver::class.java)).isNotEmpty()
    }
}
