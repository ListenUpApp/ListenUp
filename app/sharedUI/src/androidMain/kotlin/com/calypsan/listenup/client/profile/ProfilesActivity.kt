package com.calypsan.listenup.client.profile

import com.calypsan.listenup.client.features.rest.ScreenRest
import com.calypsan.listenup.client.features.rest.ProvideScreenRest
import org.koin.compose.viewmodel.koinViewModel
import com.calypsan.listenup.client.features.auth.ResetPasswordScreen
import com.calypsan.listenup.client.navigation.deviceNoun
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.calypsan.listenup.client.ListenUp
import com.calypsan.listenup.client.MainActivity
import com.calypsan.listenup.client.design.LocalDeviceContext
import com.calypsan.listenup.client.design.haptics.ProvideHaptics
import com.calypsan.listenup.client.design.motion.ProvideMotionPreferences
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.device.DeviceContextProvider
import com.calypsan.listenup.client.features.profiles.DeviceScreensHost
import com.calypsan.listenup.client.foldable.PostureProvider
import com.calypsan.listenup.client.navigation.JoinDeviceNavigation
import com.calypsan.listenup.client.navigation.MakePinNavigation
import com.calypsan.listenup.client.presentation.profiles.DeviceScreen
import com.calypsan.listenup.client.presentation.profiles.DeviceScreens
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The app while nobody's library is open: who is listening, their PIN, and someone new signing in.
 *
 * [MainActivity] belongs to one person's library and closes with it, so these screens have an activity of their own.
 * It opens [MainActivity] once a library is open.
 */
class ProfilesActivity : ComponentActivity() {
    private val rest = ScreenRest()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val screens = (application as ListenUp).profiles.screens
        lifecycleScope.launch {
            // Only while it shows: from the background Android wouldn't let it open anything.
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                val _ = screens.screen.first { it == DeviceScreen.Library }
                openLibrary()
            }
        }
        setContent {
            PostureProvider {
                ProvideMotionPreferences {
                    ProvideScreenRest(rest) { Profiles(screens) }
                }
            }
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        rest.touched()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    private fun openLibrary() {
        val library = Intent(this, MainActivity::class.java)
        intent.data?.let { link -> library.setAction(Intent.ACTION_VIEW).setData(link) }
        startActivity(library)
        finish()
    }

    /** How this activity is opened. */
    companion object {
        /** Opens the profile screens, holding on to a shared [link] for whoever comes in. */
        fun intent(
            context: Context,
            link: Uri? = null,
        ): Intent = Intent(context, ProfilesActivity::class.java).setData(link)
    }
}

/** Nobody is signed in, so nobody's own theme applies: these look as ListenUp does before anyone changes a setting. */
@Composable
private fun ProfilesActivity.Profiles(screens: DeviceScreens) {
    val screen by screens.screen.collectAsStateWithLifecycle()
    val deviceContext = remember { DeviceContextProvider(applicationContext).detect() }
    val device = deviceNoun(deviceContext)
    ListenUpTheme(darkTheme = isSystemInDarkTheme(), dynamicColor = true) {
        ProvideHaptics(hapticFeedbackEnabled = true) {
            Surface(
                modifier = Modifier.fillMaxSize().semantics { testTagsAsResourceId = true },
                color = MaterialTheme.colorScheme.surface,
            ) {
                // Behind the sign-in screens' own Back, which comes first while they have somewhere to go.
                BackHandler(enabled = screen.hasBack) { val _ = screens.back() }
                CompositionLocalProvider(LocalDeviceContext provides deviceContext) {
                    DeviceScreensHost(
                        screens = screens,
                        device = device,
                        signIn = { signIn ->
                            CompositionLocalProvider(LocalViewModelStoreOwner provides SignInOwner) {
                                JoinDeviceNavigation(
                                    signIn = signIn,
                                    device = device,
                                    isHere = screens::isHere,
                                    onSignedIn = screens::signedIn,
                                    onBack = { val _ = screens.back() },
                                )
                            }
                        },
                        resetPassword = { state ->
                            CompositionLocalProvider(LocalViewModelStoreOwner provides SignInOwner) {
                                ResetPasswordScreen(
                                    viewModel = koinViewModel(),
                                    email = state.email,
                                    onReset = screens::passwordReset,
                                    onBack = { val _ = screens.back() },
                                )
                            }
                        },
                        makePin = { state ->
                            CompositionLocalProvider(LocalViewModelStoreOwner provides SignInOwner) {
                                MakePinNavigation(state = state, device = device, onLook = screens::signedIn)
                            }
                        },
                    )
                }
            }
        }
    }
}

/** Whether Back leads anywhere inside the app. Where it doesn't, the system's own Back leaves. */
private val DeviceScreen.hasBack: Boolean
    get() = this !is DeviceScreen.People && this !is DeviceScreen.Opening && this != DeviceScreen.Library

private object SignInOwner : ViewModelStoreOwner {
    override val viewModelStore: ViewModelStore get() = ListenUpProfileScreens.signInViewModels
}
