package com.calypsan.listenup.client.features.serversupport

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.testing.UnderStatusBar
import com.calypsan.listenup.client.testing.setOptionContent
import java.io.File

/** How dark Android makes what is behind a dialog, out of 255 (`backgroundDimAmount` 0.32). */
private const val DIM = 82

/** An option that a server of [runs] is too old for. */
internal fun needs(
    version: String?,
    isAdmin: Boolean = false,
    runs: String = "0.9.1",
) = FeatureAvailability.NeedsNewerServer(version, serverVersion = runs, isAdmin = isAdmin)

/** Shows [content] as a phone would, to be drawn by [savePicture]. */
internal fun ComposeContentTestRule.showForPicture(
    isDark: Boolean,
    content: @Composable () -> Unit,
) = setOptionContent {
    UnderStatusBar(height = 32.dp) {
        ListenUpTheme(darkTheme = isDark, dynamicColor = false) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface, content = content)
        }
    }
}

/**
 * Draws the whole screen to [file], with the menus that live in windows of their own. Robolectric puts a dialog's window
 * in the corner and doesn't dim what is behind it, so a dialog is drawn where a phone shows it. A bottom sheet's window
 * fills the screen and has a scrim of its own.
 */
internal fun ComposeContentTestRule.savePicture(file: File) {
    waitForIdle()
    val dialogs = onAllNodes(isDialog())
    val count = dialogs.fetchSemanticsNodes().size
    val screen =
        if (count == 0) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        } else {
            val page = onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()
            page.copy(Bitmap.Config.ARGB_8888, true).also { screen ->
                val canvas = Canvas(screen)
                repeat(count) { index ->
                    val dialog = dialogs[index].captureToImage().asAndroidBitmap()
                    if (dialog.height < page.height) canvas.drawColor(Color.argb(DIM, 0, 0, 0))
                    canvas
                        .drawBitmap(dialog, (page.width - dialog.width) / 2f, (page.height - dialog.height) / 2f, null)
                }
            }
        }
    file.outputStream().use { screen.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
