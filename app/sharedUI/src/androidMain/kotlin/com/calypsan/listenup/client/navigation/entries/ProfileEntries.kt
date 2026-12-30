package com.calypsan.listenup.client.navigation.entries

import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.design.LocalDeviceContext
import com.calypsan.listenup.client.design.LocalDeviceProfiles
import com.calypsan.listenup.client.features.devicesignin.PinOnPhoneScreen
import com.calypsan.listenup.client.navigation.rememberServerName
import com.calypsan.listenup.client.features.profiles.PinSetupEnd
import com.calypsan.listenup.client.features.profiles.PinSetupScreen
import com.calypsan.listenup.client.design.components.rememberUserAvatarImage
import com.calypsan.listenup.client.presentation.profiles.FacePhoto
import com.calypsan.listenup.client.presentation.profiles.ProfileFace
import com.calypsan.listenup.client.presentation.profiles.LeaveToAdd
import com.calypsan.listenup.client.presentation.profiles.PinGoal
import com.calypsan.listenup.client.presentation.profiles.PinSetupViewModel
import com.calypsan.listenup.client.navigation.PinSetup
import listenup.composeapp.generated.resources.profiles_notice_cant_add
import listenup.composeapp.generated.resources.profiles_pin_changed
import listenup.composeapp.generated.resources.profiles_pin_added
import listenup.composeapp.generated.resources.Res
import org.jetbrains.compose.resources.getString
import org.koin.compose.koinInject
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.material3.SnackbarHostState
import kotlinx.coroutines.CoroutineScope
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.features.profile.AvatarPick
import androidx.compose.ui.platform.LocalContext
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.calypsan.listenup.client.navigation.popFrom
import com.calypsan.listenup.client.navigation.BookDetail
import com.calypsan.listenup.client.navigation.CreateShelf
import com.calypsan.listenup.client.navigation.EditProfile
import com.calypsan.listenup.client.navigation.ListeningHistory
import com.calypsan.listenup.client.navigation.ShelfDetail
import com.calypsan.listenup.client.navigation.UserProfile
import com.calypsan.listenup.client.presentation.profile.EditProfileViewModel
import com.calypsan.listenup.client.util.decodePickedImageAsJpeg
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel

/** User profile navigation entries. */
internal fun EntryProviderScope<NavKey>.profileEntries(
    backStack: NavBackStack<NavKey>,
    profileRefreshKey: Int,
    onProfileRefreshed: () -> Unit,
    scope: CoroutineScope,
    snackbarHostState: SnackbarHostState,
) {
    entry<UserProfile> { args ->
        com.calypsan.listenup.client.features.profile.UserProfileScreen(
            userId = args.userId,
            onBack = {
                backStack.popFrom(args)
            },
            onEditClick = {
                backStack.add(EditProfile)
            },
            onBookClick = { bookId ->
                backStack.add(BookDetail(bookId))
            },
            onShelfClick = { shelfId ->
                backStack.add(ShelfDetail(shelfId))
            },
            onCreateShelfClick = {
                backStack.add(CreateShelf)
            },
            onHistoryClick = {
                backStack.add(ListeningHistory())
            },
            refreshKey = profileRefreshKey,
        )
    }
    entry<EditProfile> {
        // Hoist the VM so both the screen and the photo picker share the same instance.
        val viewModel: EditProfileViewModel = koinViewModel()
        val pinSetup: PinSetupViewModel = koinViewModel()
        val pinOffer by pinSetup.offer.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val photoScope = rememberCoroutineScope()
        // The picked photo waits here for the Adjust photo editor; nothing is staged until Done.
        var pick by remember { mutableStateOf<AvatarPick?>(null) }

        val imagePicker =
            rememberLauncherForActivityResult(
                contract = ActivityResultContracts.PickVisualMedia(),
            ) { uri: Uri? ->
                uri?.let { selectedUri ->
                    photoScope.launch {
                        val bytes = decodePickedImageAsJpeg(context, selectedUri, AVATAR_QUALITY)
                        // A file that cannot be read opens the editor on "Couldn't open this photo".
                        pick = if (bytes != null) AvatarPick.Picked(bytes) else AvatarPick.Undecodable
                    }
                }
            }

        com.calypsan.listenup.client.features.profile.EditProfileScreen(
            onBack = {
                backStack.popFrom(EditProfile)
                onProfileRefreshed()
            },
            onPickImage = {
                imagePicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            },
            pickResult = pick,
            onPickConsumed = { pick = null },
            viewModel = viewModel,
            pinOffer = pinOffer,
            onSetPin = { backStack.add(PinSetup(toAddSomeone = false)) },
        )
    }
    entry<PinSetup> { args ->
        PinSetupEntry(args = args, backStack = backStack, scope = scope, snackbarHostState = snackbarHostState)
    }
}

/** [scope] and [snackbarHostState] outlive this screen, which has closed by the time there is something to say. */
@Composable
private fun PinSetupEntry(
    args: PinSetup,
    backStack: NavBackStack<NavKey>,
    scope: CoroutineScope,
    snackbarHostState: SnackbarHostState,
) {
    val users: UserRepository = koinInject()
    val user by remember(users) { users.observeCurrentUser() }.collectAsStateWithLifecycle(initialValue = null)
    val profiles = LocalDeviceProfiles.current
    val photo = rememberUserAvatarImage(user?.idString.orEmpty())
    val face =
        ProfileFace(
            id = "",
            name = user?.displayName.orEmpty(),
            userId = user?.idString.orEmpty(),
            email = null,
            needsSignIn = false,
            photo = photo?.let { FacePhoto(path = it.localPath, frame = it.frame, version = it.cacheKey) },
        )
    // A remote is a poor way to type a password, and whoever is here has it on their phone already.
    var asksOnPhone by rememberSaveable(args) { mutableStateOf(args.toAddSomeone) }
    if (asksOnPhone && LocalDeviceContext.current.isLeanback) {
        if (user == null) return
        PinOnPhoneScreen(
            face = face,
            serverName = rememberServerName(),
            isJoining = false,
            onLook = { val _ = profiles?.leaveToAdd() },
            onPassword = { asksOnPhone = false },
        )
        return
    }
    PinSetupScreen(
        goal = if (args.toAddSomeone) PinGoal.ADD_SOMEONE else PinGoal.OWN_PIN,
        face = face,
        device = profiles?.device.orEmpty(),
        viewModel = koinViewModel(),
        resetPassword = { koinViewModel() },
        onEnd = { end ->
            when (end) {
                PinSetupEnd.LEFT -> {
                    backStack.popFrom(args)
                }

                PinSetupEnd.ADDED, PinSetupEnd.CHANGED -> {
                    backStack.popFrom(args)
                    val words =
                        if (end ==
                            PinSetupEnd.ADDED
                        ) {
                            Res.string.profiles_pin_added
                        } else {
                            Res.string.profiles_pin_changed
                        }
                    scope.launch { snackbarHostState.showSnackbar(getString(words)) }
                }

                PinSetupEnd.READY_TO_ADD -> {
                    scope.launch {
                        if (profiles?.leaveToAdd() == LeaveToAdd.LEFT) return@launch
                        backStack.popFrom(args)
                        snackbarHostState.showSnackbar(
                            getString(Res.string.profiles_notice_cant_add, profiles?.device.orEmpty()),
                        )
                    }
                }
            }
        },
    )
}

// ── Avatar compression helpers ─────────────────────────────────────────────────

private const val AVATAR_QUALITY = 85
