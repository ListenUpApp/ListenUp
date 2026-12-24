package com.calypsan.listenup.client.features.serversupport

import androidx.compose.runtime.CompositionLocalProvider
import com.calypsan.listenup.client.design.components.LocalAskServerAgain
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.features.bookdetail.components.MarkCompleteDialog
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.time.Duration

private const val FRAME_MS = 16L

/**
 * [ServerSupportSnapshotExportTest] for "Mark as finished" on a phone on its side at the largest text, as it opens and
 * after a drag. Compose's test clock never finds that window idle, so this has no Compose rule: it draws the window
 * after a set time. Without `LU_SERVER_SUPPORT_DIR` it does nothing.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkFinishedLandscapeExportTest {
    private lateinit var dir: File

    @Before
    fun setUp() {
        val target = System.getenv("LU_SERVER_SUPPORT_DIR")
        assumeTrue("LU_SERVER_SUPPORT_DIR not set", target != null)
        dir = File(checkNotNull(target)).apply { mkdirs() }
    }

    @Test
    @Config(qualifiers = "en-rUS-w568dp-h320dp-land-xhdpi", fontScale = 2f)
    fun finishedLandscape() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            ListenUpTheme(darkTheme = false, dynamicColor = false) {
                CompositionLocalProvider(LocalAskServerAgain provides {}) {
                    MarkCompleteDialog(
                        startedAtMs = null,
                        onConfirm = { _, _ -> },
                        onDismiss = {},
                        startDay = needs("0.9.7"),
                        finishDay = needs("0.9.4"),
                    )
                }
            }
        }
        letPass(millis = 500)
        val dialog = checkNotNull(ShadowDialog.getLatestDialog().window).decorView
        saveView("9-mark-finished-old-largest-landscape", dialog)

        dialog.dragUp(distance = dialog.height)
        letPass(millis = 500)
        saveView("9-mark-finished-old-largest-landscape-end", dialog)
    }

    private fun needs(version: String) = FeatureAvailability.NeedsNewerServer(version, serverVersion = "0.9.1", isAdmin = false)

    private fun letPass(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    private fun View.dragUp(distance: Int) {
        val steps = 20
        val start = SystemClock.uptimeMillis()
        for (step in 0..steps) {
            val action =
                when (step) {
                    0 -> MotionEvent.ACTION_DOWN
                    steps -> MotionEvent.ACTION_UP
                    else -> MotionEvent.ACTION_MOVE
                }
            val y = height / 2f - distance * step / steps
            dispatchTouchEvent(MotionEvent.obtain(start, start + step * FRAME_MS, action, width / 2f, y, 0))
            letPass(millis = FRAME_MS)
        }
    }

    private fun saveView(
        name: String,
        view: View,
    ) {
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(picture))
        File(dir, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
