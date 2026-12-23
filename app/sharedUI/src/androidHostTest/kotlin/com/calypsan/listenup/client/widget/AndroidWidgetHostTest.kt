package com.calypsan.listenup.client.widget

import android.app.AlarmManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class AndroidWidgetHostTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))

    @Test
    fun aPlayingWidgetIsLookedInOnWithoutWakingThePhone() {
        val host = AndroidWidgetHost(context)
        host.watchOver(isPlaying = true)
        host.watchOver(isPlaying = true)
        val alarm = alarms.scheduledAlarms.single()
        alarm.getType() shouldBe AlarmManager.ELAPSED_REALTIME
        alarms.fireAlarm(alarm)
        val intent = shadowOf(context as android.app.Application).broadcastIntents.single()
        WidgetCommand.from(intent) shouldBe WidgetCommand.Refresh
        intent.component shouldBe ComponentName(context, WidgetCommandReceiver::class.java)
    }

    @Test
    fun aPausedWidgetIsLeftAlone() {
        val host = AndroidWidgetHost(context)
        host.watchOver(isPlaying = true)
        host.watchOver(isPlaying = false)
        alarms.scheduledAlarms.shouldBeEmpty()
    }

    @Test
    fun aWidgetIsNoticedWhenPlaced() {
        val host = AndroidWidgetHost(context)
        host.placed.value shouldBe false
        shadowOf(AppWidgetManager.getInstance(context))
            .createWidget(NowListeningWidgetReceiver::class.java, com.calypsan.listenup.client.composeapp.R.layout.widget_loading)
        host.onWidgetsChanged()
        host.placed.value shouldBe true
        host.redraws.value shouldBe 1
    }

    @Test
    fun commandsSurviveTheirBroadcastAndNoOtherAppCanSendThem() {
        for (command in listOf(WidgetCommand.Play("orbit"), WidgetCommand.Pause, WidgetCommand.Refresh)) {
            WidgetCommand.from(command.toIntent(context)) shouldBe command
        }
        WidgetCommand.from(Intent("anything.else")) shouldBe null
        context.packageManager
            .getReceiverInfo(
                ComponentName(context, WidgetCommandReceiver::class.java),
                PackageManager.ComponentInfoFlags.of(0),
            ).exported shouldBe false
    }

    @Test
    fun aChangeOfLanguageReachesTheWidget() {
        val changed = Intent(Intent.ACTION_LOCALE_CHANGED).setPackage(context.packageName)
        val receivers = context.packageManager.queryBroadcastReceivers(changed, PackageManager.ResolveInfoFlags.of(0))
        receivers.map { it.activityInfo.name } shouldContain NowListeningWidgetReceiver::class.java.name
    }
}
