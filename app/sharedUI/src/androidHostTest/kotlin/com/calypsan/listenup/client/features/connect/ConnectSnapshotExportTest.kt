package com.calypsan.listenup.client.features.connect

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.serversupport.savePicture
import com.calypsan.listenup.client.features.serversupport.showForPicture
import com.calypsan.listenup.client.presentation.connect.ServerSelectUiState
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the connect pages in every state, on a phone and on a television. Off unless LU_SNAPSHOT_DIR names a
 * directory, so it never runs in CI.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(ParameterizedRobolectricTestRunner::class)
class ConnectSnapshotExportTest(
    private val look: String,
) {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val dir = System.getenv("LU_SNAPSHOT_DIR")

    @Before
    fun onlyWhenAsked() {
        assumeTrue("Set LU_SNAPSHOT_DIR to export the connect pages", !dir.isNullOrBlank())
        if (look == LARGEST) RuntimeEnvironment.setFontScale(2f)
    }

    @Test
    @Config(qualifiers = PHONE)
    fun phoneFound() = phone("a-found") { Picker(found(JuniperHouse)) }

    @Test
    @Config(qualifiers = PHONE)
    fun phoneSearching() = phone("a-search") { Picker(Searching) }

    @Test
    @Config(qualifiers = PHONE)
    fun phoneNothingFound() = phone("a-none") { Picker(NothingFound) }

    @Test
    @Config(qualifiers = PHONE)
    fun phoneAddress() = phone("a-address") { EmptyAddressPage() }

    @Test
    @Config(qualifiers = TELEVISION)
    fun televisionFound() = television("t-found") { Picker(found(JuniperHouse)) }

    @Test
    @Config(qualifiers = TELEVISION)
    fun televisionSearching() = television("t-search") { Picker(Searching) }

    @Test
    @Config(qualifiers = TELEVISION)
    fun televisionNothingFound() = television("t-none") { Picker(NothingFound) }

    @Test
    @Config(qualifiers = TELEVISION)
    fun televisionAddress() = television("t-address") { EmptyAddressPage() }

    @Composable
    private fun Picker(state: ServerSelectUiState) = ServerSelectContent(state = state, onSelect = {}, onAddManually = {}, onRescan = {})

    private fun phone(
        name: String,
        page: @Composable () -> Unit,
    ) {
        composeRule.showForPicture(isDark = look == DARK, content = page)
        save(name)
    }

    private fun television(
        name: String,
        page: @Composable () -> Unit,
    ) {
        assumeTrue("A television's pages are always dark here", look != DARK)
        composeRule.setContent { RoomTheme { OnTelevision(page) } }
        save(name)
    }

    private fun save(name: String) = composeRule.savePicture(File(dir, "$name$look.png"))

    companion object {
        private const val PHONE = "w390dp-h844dp-xhdpi"
        private const val TELEVISION = "w960dp-h540dp-land-television-xhdpi-notouch-dpad"
        private const val DARK = "-dark"
        private const val LARGEST = "-largest-text"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "look={0}")
        fun looks(): List<Array<Any>> = [arrayOf(""), arrayOf(DARK), arrayOf(LARGEST)]
    }
}
