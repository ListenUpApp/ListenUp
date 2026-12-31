package com.calypsan.listenup.client.features.profiles

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import com.calypsan.listenup.api.dto.image.ImageFrame
import com.calypsan.listenup.client.design.LocalDeviceContext
import com.calypsan.listenup.client.design.components.stableColorForUserId
import com.calypsan.listenup.client.design.image.decodePhotosWithBitmapFactory
import com.calypsan.listenup.client.design.image.restoreCoil
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.device.DeviceContext
import com.calypsan.listenup.client.device.DeviceType
import com.calypsan.listenup.client.features.tv.RemoteKeys
import com.calypsan.listenup.client.presentation.profiles.DeviceScreen
import com.calypsan.listenup.client.presentation.profiles.FacePhoto
import com.calypsan.listenup.client.presentation.profiles.PasswordReason
import com.calypsan.listenup.client.presentation.profiles.ProfileFace
import io.kotest.matchers.shouldBe
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

private const val PHONE = "w412dp-h915dp-xhdpi"
private const val TELEVISION = "w960dp-h540dp-land-television-xhdpi-notouch-dpad"

/** The shirt in [portrait], a colour nothing else on these screens has. */
private val Shirt = Color.rgb(0, 170, 60)

/**
 * The people of this device are drawn with the photos it keeps, on every screen outside a library. With LU_SNAPSHOT_DIR
 * naming a directory, the lists are written there to be looked at.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class KeptPhotoTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val file = portrait()
    private val ines =
        ProfileFace(
            id = "a",
            name = "Ines Varga",
            userId = "u1",
            photo = FacePhoto(file.path, ImageFrame(focusX = 0.5, focusY = 0.45, zoom = 1.3)),
        )
    private val theo = ProfileFace(id = "b", name = "Theo Marsh", userId = "u-2")

    @Before
    fun decodeFiles() {
        decodePhotosWithBitmapFactory()
    }

    @After
    fun tearDown() {
        restoreCoil()
    }

    private fun show(
        type: DeviceType,
        content: @Composable () -> Unit,
    ) = composeRule.setContent {
        CompositionLocalProvider(
            LocalDeviceContext provides DeviceContext(type),
            LocalInputModeManager provides if (type == DeviceType.Tv) RemoteKeys else LocalInputModeManager.current,
        ) {
            ListenUpTheme(darkTheme = type == DeviceType.Tv, dynamicColor = false, content = content)
        }
    }

    private fun picture(): Bitmap {
        composeRule.waitForIdle()
        return composeRule.onRoot().captureToImage().asAndroidBitmap()
    }

    /** How many of a sample of the screen's points show the photo. */
    private fun photoPoints(): Int {
        val now = picture()
        return (0 until now.width step 3).sumOf { x -> (0 until now.height step 3).count { y -> now.isShirt(x, y) } }
    }

    private fun Bitmap.isShirt(
        x: Int,
        y: Int,
    ) = getPixel(x, y).let { Color.green(it) > 140 && Color.red(it) < 60 && Color.blue(it) < 110 }

    private fun awaitPhoto() {
        composeRule.waitUntil(timeoutMillis = 10_000) { photoPoints() > 20 }
        composeRule.onAllNodesWithText("IV").fetchSemanticsNodes().size shouldBe 0
    }

    private fun export(name: String) {
        val dir = System.getenv("LU_SNAPSHOT_DIR")
        if (dir.isNullOrBlank()) return
        composeRule.mainClock.advanceTimeBy(2_000)
        val now = picture()
        File(dir, "$name.png").outputStream().use { now.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Composable
    private fun People(vararg faces: ProfileFace) =
        PeopleScreen(
            state = DeviceScreen.People(faces.toList(), lastId = "a"),
            device = "phone",
            actions =
                PeopleActions(choose = {}, add = {}, askToRemove = {}, yes = {}, no = {}, noticeShown = {}),
        )

    @Test
    fun `the list on a phone`() {
        show(DeviceType.Phone) { People(ines, theo) }
        awaitPhoto()
        export("phone-people")
    }

    @Test
    @Config(qualifiers = TELEVISION)
    fun `the list on a television`() {
        show(DeviceType.Tv) { People(ines, theo) }
        awaitPhoto()
        export("tv-people")
    }

    @Test
    fun `the keypad on a phone`() {
        show(DeviceType.Phone) { Keypad() }
        awaitPhoto()
        export("phone-pin")
    }

    @Test
    @Config(qualifiers = TELEVISION)
    fun `the keypad on a television`() {
        show(DeviceType.Tv) { Keypad() }
        awaitPhoto()
        export("tv-pin")
    }

    @Composable
    private fun Keypad() =
        EnterPinScreen(
            state = DeviceScreen.EnterPin(ines),
            device = "phone",
            onPin = {},
            onForgot = {},
            onTryAgain = {},
            onBack = {},
        )

    @Test
    fun `the password on a phone`() {
        show(DeviceType.Phone) { Password() }
        awaitPhoto()
    }

    @Test
    @Config(qualifiers = TELEVISION)
    fun `the password on a television`() {
        show(DeviceType.Tv) { Password() }
        awaitPhoto()
    }

    @Composable
    private fun Password() =
        EnterPasswordScreen(
            state = DeviceScreen.EnterPassword(ines, PasswordReason.FORGOT_PIN),
            device = "phone",
            onPassword = {},
            onForgotPassword = {},
            onBack = {},
        )

    @Test
    fun `a library opening on a phone`() {
        show(DeviceType.Phone) { OpeningScreen(DeviceScreen.Opening(ines)) }
        awaitPhoto()
    }

    @Test
    @Config(qualifiers = TELEVISION)
    fun `a library opening on a television`() {
        show(DeviceType.Tv) { OpeningScreen(DeviceScreen.Opening(ines)) }
        awaitPhoto()
    }

    @Test
    fun `a file that is no picture, or is gone, leaves the initials`() {
        val broken = File.createTempFile("broken", ".jpg").apply { writeText("not a picture") }
        val gone = File(broken.parentFile, "gone.jpg")
        show(DeviceType.Phone) {
            People(ines.copy(photo = FacePhoto(broken.path)), theo.copy(photo = FacePhoto(gone.path)))
        }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            val shown = picture()
            // Both on their own colours: the plain circle they wait on is grey.
            [ines, theo].all { shown.has(it.userId) }
        }
        photoPoints() shouldBe 0
    }

    private fun Bitmap.has(userId: String): Boolean {
        val colour = stableColorForUserId(userId)
        val wanted = Color.rgb((colour.red * 255).toInt(), (colour.green * 255).toInt(), (colour.blue * 255).toInt())
        return (0 until width step 3).sumOf { x ->
            (0 until height step 3).count { y -> getPixel(x, y).isNearly(wanted) }
        } > 100
    }

    private fun Int.isNearly(other: Int) =
        [Color.red(this) - Color.red(other), Color.green(this) - Color.green(other), Color.blue(this) - Color.blue(other)]
            .all { it in -4..4 }

    /** An invented person against a pale wall. */
    private fun portrait(): File {
        val bitmap = Bitmap.createBitmap(480, 600, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun oval(
            colour: Int,
            box: RectF,
        ) = canvas.drawOval(box, paint.apply { color = colour })

        canvas.drawColor(Color.rgb(190, 214, 232))
        oval(Color.rgb(62, 39, 28), RectF(130f, 90f, 350f, 390f))
        oval(Shirt, RectF(70f, 390f, 410f, 760f))
        canvas.drawRect(205f, 340f, 275f, 420f, paint.apply { color = Color.rgb(205, 150, 120) })
        oval(Color.rgb(224, 172, 140), RectF(160f, 140f, 320f, 370f))
        oval(Color.rgb(62, 39, 28), RectF(150f, 100f, 330f, 200f))
        oval(Color.rgb(50, 32, 24), RectF(198f, 240f, 212f, 254f))
        oval(Color.rgb(50, 32, 24), RectF(268f, 240f, 282f, 254f))
        oval(Color.rgb(170, 80, 80), RectF(218f, 312f, 262f, 326f))
        return File.createTempFile("portrait", ".jpg").apply {
            deleteOnExit()
            outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        }
    }
}
