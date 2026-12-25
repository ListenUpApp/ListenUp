package com.calypsan.listenup.client.features.settings

import listenup.composeapp.generated.resources.device_sign_in_row_title
import listenup.composeapp.generated.resources.device_sign_in_row_text
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.design.components.SettingRow
import com.calypsan.listenup.client.design.components.SegmentedGroup
import com.calypsan.listenup.client.design.components.ExplainedName
import com.calypsan.listenup.client.design.LocalDeviceApprovals
import com.calypsan.listenup.client.design.DeviceApprovals
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.LaunchedEffect
import com.calypsan.listenup.client.design.components.bottomClearance
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.client.design.components.LandingHost
import com.calypsan.listenup.client.design.components.landingHalo
import com.calypsan.listenup.client.design.components.landingViewport
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.TwoPaneMinWidth
import com.calypsan.listenup.client.design.components.DetailUnavailable
import com.calypsan.listenup.client.design.components.FullScreenLoadingIndicator
import com.calypsan.listenup.client.design.components.HeroNavRow
import com.calypsan.listenup.client.design.components.ListenUpDestructiveDialog
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicatorSmall
import com.calypsan.listenup.client.design.components.SectionGroup
import com.calypsan.listenup.client.design.components.SectionSegment
import com.calypsan.listenup.client.design.components.TonalIconTile
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.theme.extendedColors
import com.calypsan.listenup.client.features.settings.search.SettingLanding
import com.calypsan.listenup.client.presentation.error.localized
import com.calypsan.listenup.client.presentation.settings.DeviceRow
import com.calypsan.listenup.client.presentation.settings.DevicesUiState
import com.calypsan.listenup.client.presentation.settings.DevicesViewModel
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import com.calypsan.listenup.client.util.relativeLastActive
import kotlin.time.Clock
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_back
import listenup.composeapp.generated.resources.common_cancel
import listenup.composeapp.generated.resources.devices_active
import listenup.composeapp.generated.resources.devices_current_session
import listenup.composeapp.generated.resources.devices_empty
import listenup.composeapp.generated.resources.devices_note_sign_out_effect
import listenup.composeapp.generated.resources.devices_other_devices
import listenup.composeapp.generated.resources.devices_sign_out_all_others
import listenup.composeapp.generated.resources.devices_signing_out_others
import listenup.composeapp.generated.resources.devices_sign_out_all_others_confirm
import listenup.composeapp.generated.resources.devices_sign_out_device
import listenup.composeapp.generated.resources.devices_signed_in_count
import listenup.composeapp.generated.resources.devices_this_device
import listenup.composeapp.generated.resources.devices_title
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import com.calypsan.listenup.client.design.theme.ContentShapes
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.calypsan.listenup.client.design.theme.HeroInk

/**
 * Lists the caller's active sessions ("devices") and lets them revoke a single
 * device or sign out every other device — this one always stays signed in.
 *
 * Rebuilt to the M3 Expressive mockup: a primaryContainer color-block hero showing the
 * current device, an Other Devices section with tinted icon tiles and per-row sign-out,
 * a note line, and a destructive "Sign out all other devices" button. Wide layout (≥
 * [TwoPaneMinWidth]) mirrors the desktop mockup with a fixed left session panel and a right
 * Other Devices column.
 *
 * The [DevicesViewModel] owns the authoritative session list; revoking a row re-fetches
 * rather than mutating optimistically, so the UI is a pure render of [DevicesUiState].
 *
 * @param onBack Navigate back to Settings.
 * @param landing The setting to open at, from a search in Settings.
 * @param approvals What signs another device in from here.
 * @param viewModel The Devices ViewModel, provided via Koin.
 */
@Composable
fun DevicesScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    landing: SettingLanding? = null,
    approvals: DeviceApprovals? = LocalDeviceApprovals.current,
    viewModel: DevicesViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val signInAvailability by viewModel.signInAvailability.collectAsStateWithLifecycle()
    val approved = approvals?.count ?: 0
    var seenApproved by rememberSaveable { mutableIntStateOf(approved) }
    LaunchedEffect(approved) {
        if (approved > seenApproved) viewModel.deviceApproved()
        seenApproved = approved
    }
    var showSignOutOthersDialog by remember { mutableStateOf(false) }

    if (showSignOutOthersDialog) {
        ListenUpDestructiveDialog(
            onDismissRequest = { showSignOutOthersDialog = false },
            title = stringResource(Res.string.devices_sign_out_all_others),
            text = stringResource(Res.string.devices_sign_out_all_others_confirm),
            confirmText = stringResource(Res.string.devices_sign_out_all_others),
            onConfirm = {
                showSignOutOthersDialog = false
                viewModel.signOutOtherDevices()
            },
            dismissText = stringResource(Res.string.common_cancel),
        )
    }

    val windowSizeClass = currentWindowAdaptiveInfoV2().windowSizeClass
    val isWide = windowSizeClass.isWidthAtLeastBreakpoint(TwoPaneMinWidth.value.toInt())

    LandingHost(landing = landing, isLoaded = state is DevicesUiState.Ready) {
        DevicesBody(
            state = state,
            isWide = isWide,
            onBack = onBack,
            onRevokeDevice = viewModel::revokeDevice,
            onSignOutOthers = { showSignOutOthersDialog = true },
            onRetry = viewModel::retry,
            modifier = modifier,
            signInAvailability = signInAvailability,
            onSignInDevice = { approvals?.run { typeCode() } },
        )
    }
}

@Composable
internal fun DevicesBody(
    state: DevicesUiState,
    isWide: Boolean,
    onBack: () -> Unit,
    onRevokeDevice: (String) -> Unit,
    onSignOutOthers: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    signInAvailability: FeatureAvailability = FeatureAvailability.Available,
    onSignInDevice: () -> Unit = {},
) {
    val signInRow: @Composable () -> Unit = { SignInDeviceRow(signInAvailability, onSignInDevice) }
    when (state) {
        is DevicesUiState.Loading -> {
            FullScreenLoadingIndicator(modifier = modifier)
        }

        is DevicesUiState.Error -> {
            DetailUnavailable(
                message = state.error.localized(),
                onBack = onBack,
                onRetry = onRetry,
                modifier = modifier,
            )
        }

        is DevicesUiState.Ready -> {
            val nowMs = remember { Clock.System.now().toEpochMilliseconds() }
            val currentDevice = state.devices.firstOrNull { it.isCurrent }
            val otherDevices = state.devices.filter { !it.isCurrent }

            if (isWide) {
                DevicesWideLayout(
                    state = state,
                    currentDevice = currentDevice,
                    otherDevices = otherDevices,
                    nowMs = nowMs,
                    onBack = onBack,
                    onRevokeDevice = onRevokeDevice,
                    onSignOutOthers = onSignOutOthers,
                    signInRow = signInRow,
                    modifier = modifier,
                )
            } else {
                DevicesPhoneLayout(
                    state = state,
                    currentDevice = currentDevice,
                    otherDevices = otherDevices,
                    nowMs = nowMs,
                    onBack = onBack,
                    onRevokeDevice = onRevokeDevice,
                    onSignOutOthers = onSignOutOthers,
                    signInRow = signInRow,
                    modifier = modifier,
                )
            }
        }
    }
}

// ─────────────────────────── Phone layout ────────────────────────────

@Composable
private fun DevicesPhoneLayout(
    state: DevicesUiState.Ready,
    currentDevice: DeviceRow?,
    otherDevices: List<DeviceRow>,
    nowMs: Long,
    onBack: () -> Unit,
    onRevokeDevice: (String) -> Unit,
    onSignOutOthers: () -> Unit,
    signInRow: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    Box(modifier) {
        LazyColumn(
            state = listState,
            modifier =
                Modifier
                    .landingViewport(listState) { setting ->
                        when (setting) {
                            SettingId.SIGN_IN_DEVICE -> SIGN_IN_INDEX
                            SettingId.SIGN_OUT_OTHER_DEVICES -> OTHER_DEVICES_INDEX
                            else -> null
                        }
                    }.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 32.dp + bottomClearance()),
        ) {
            // Hero — primaryContainer block with rounded bottom corners
            item(key = "hero", contentType = "hero") {
                DevicesHero(
                    totalCount = state.devices.size,
                    currentDevice = currentDevice,
                    onBack = onBack,
                    isWide = false,
                )
            }

            item(key = ITEM_SIGN_IN, contentType = ITEM_SIGN_IN) {
                Column(modifier = Modifier.padding(start = Spacing.lg, end = Spacing.lg, top = 22.dp)) { signInRow() }
            }

            // Other Devices section
            item(key = ITEM_OTHER_DEVICES, contentType = ITEM_OTHER_DEVICES) {
                Spacer(modifier = Modifier.height(22.dp))
                Column(modifier = Modifier.padding(horizontal = Spacing.lg)) {
                    DevicesOtherSection(
                        otherDevices = otherDevices,
                        signingOut = state.signingOut,
                        nowMs = nowMs,
                        onRevokeDevice = onRevokeDevice,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    DevicesNoteRow()
                    Spacer(modifier = Modifier.height(22.dp))
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        SignOutAllOthersButton(onClick = onSignOutOthers, isBusy = state.signingOutOthers)
                    }
                }
            }
        }
        // The hero scrolls away, but its colour stays behind the clock, so no row runs under it.
        Spacer(
            Modifier
                .fillMaxWidth()
                .windowInsetsTopHeight(WindowInsets.statusBars)
                .background(MaterialTheme.colorScheme.primaryContainer),
        )
    }
}

// ─────────────────────────── Wide layout ─────────────────────────────

@Composable
private fun DevicesWideLayout(
    state: DevicesUiState.Ready,
    currentDevice: DeviceRow?,
    otherDevices: List<DeviceRow>,
    nowMs: Long,
    onBack: () -> Unit,
    onRevokeDevice: (String) -> Unit,
    onSignOutOthers: () -> Unit,
    signInRow: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    // The phone's hero reaches behind the status bar; these panels don't, so they start under it.
    Column(modifier = modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
        // Wide hero — flat bar with back, title, count, and sign-out-all button
        DevicesWideHero(
            totalCount = state.devices.size,
            onBack = onBack,
            onSignOutOthers = onSignOutOthers,
            isSigningOutOthers = state.signingOutOthers,
        )

        // Two-column body: left = current session card, right = other devices list
        Row(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // Left: current session panel (~400dp)
            Surface(
                modifier = Modifier.width(400.dp),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Column(modifier = Modifier.padding(26.dp)) {
                    Text(
                        text = stringResource(Res.string.devices_current_session).uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = HeroInk.muted(),
                        letterSpacing = 1.2.sp,
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    if (currentDevice != null) {
                        ThisDeviceCardContent(device = currentDevice, inHero = true)
                    }
                }
            }

            // Right: signing one in, other devices + note
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = bottomClearance()),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                item(key = ITEM_SIGN_IN, contentType = ITEM_SIGN_IN) {
                    signInRow()
                    Spacer(modifier = Modifier.height(16.dp))
                }
                item(key = ITEM_OTHER_DEVICES, contentType = ITEM_OTHER_DEVICES) {
                    DevicesOtherSection(
                        otherDevices = otherDevices,
                        signingOut = state.signingOut,
                        nowMs = nowMs,
                        onRevokeDevice = onRevokeDevice,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    DevicesNoteRow()
                }
            }
        }
    }
}

private const val ITEM_SIGN_IN = "sign-in"
private const val ITEM_OTHER_DEVICES = "other-devices"

/** Where the other devices, and the button that signs them all out, come in the phone's list: after the hero and signing one in. */
private const val SIGN_IN_INDEX = 1
private const val OTHER_DEVICES_INDEX = 2

// ─────────────────────────── Hero blocks ─────────────────────────────

@Composable
private fun DevicesHero(
    totalCount: Int,
    currentDevice: DeviceRow?,
    onBack: () -> Unit,
    isWide: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = ContentShapes.hero,
    ) {
        Column(modifier = Modifier.padding(bottom = 24.dp)) {
            // Nav row: back button + signed-in count pill
            HeroNavRow(
                onBack = onBack,
                buttonBackground = HeroInk.wash(),
                applyStatusBarInset = !isWide,
                actions = {
                    SignedInCountPill(count = totalCount)
                },
            )

            // Title
            Text(
                text = stringResource(Res.string.devices_title),
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(start = 20.dp, top = 6.dp, bottom = 20.dp).semantics { heading() },
                letterSpacing = (-1.4).sp,
            )

            // This Device inner card
            if (currentDevice != null) {
                Surface(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = HeroInk.wash(),
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Box(modifier = Modifier.padding(18.dp)) {
                        ThisDeviceCardContent(device = currentDevice, inHero = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun DevicesWideHero(
    totalCount: Int,
    onBack: () -> Unit,
    onSignOutOthers: () -> Unit,
    isSigningOutOthers: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.xl, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val haptics = LocalHaptics.current

            // Back button
            IconButton(
                onClick = {
                    haptics.press()
                    onBack()
                },
                modifier =
                    Modifier
                        .size(52.dp)
                        .background(
                            color = HeroInk.wash(),
                            shape = MaterialTheme.shapes.medium,
                        ),
            ) {
                Icon(
                    imageVector = ListenUpIcons.ArrowBack,
                    contentDescription = stringResource(Res.string.common_back),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }

            Column {
                Text(
                    text = stringResource(Res.string.devices_title),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    letterSpacing = (-1.4).sp,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(Res.string.devices_signed_in_count, totalCount),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = HeroInk.muted(),
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            // Sign out all others — destructive tonal
            SignOutAllOthersButton(
                onClick = onSignOutOthers,
                isBusy = isSigningOutOthers,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            )
        }
    }
}

// ─────────────────────────── This Device card ─────────────────────────

@Composable
private fun ThisDeviceCardContent(
    device: DeviceRow,
    inHero: Boolean,
    modifier: Modifier = Modifier,
) {
    val visual = deviceVisualFor(device.glyph)
    val inkColor =
        if (inHero) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        }
    val subColor =
        if (inHero) {
            HeroInk.mutedOnWash()
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    val tone = visual.color.current
    val tileBg =
        if (inHero) {
            HeroInk.wash()
        } else {
            tone.container
        }
    val tileIconTint = if (inHero) inkColor else tone.content

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Device icon tile
        Box(
            modifier =
                Modifier
                    .size(56.dp)
                    .background(tileBg, MaterialTheme.shapes.large),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = visual.icon,
                contentDescription = null,
                modifier = Modifier.size(30.dp),
                tint = tileIconTint,
            )
        }

        // Text content
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Text(
                    text = device.displayName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = inkColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                    letterSpacing = (-0.5).sp,
                )
                // "THIS DEVICE" chip
                ThisDeviceChip(inHero = inHero, inkColor = inkColor)
            }

            if (device.secondary.isNotBlank()) {
                Text(
                    text = device.secondary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = subColor,
                    modifier = Modifier.padding(top = 4.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Active dot + label
            Row(
                modifier = Modifier.padding(top = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(8.dp)
                            .background(MaterialTheme.extendedColors.success, CircleShape),
                )
                Text(
                    text = stringResource(Res.string.devices_active),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = subColor,
                )
            }
        }
    }
}

@Composable
private fun ThisDeviceChip(
    inHero: Boolean,
    inkColor: Color,
) {
    Surface(
        shape = CircleShape,
        color =
            if (inHero) {
                HeroInk.wash()
            } else {
                MaterialTheme.colorScheme.primary
            },
        contentColor = if (inHero) inkColor else MaterialTheme.colorScheme.onPrimary,
    ) {
        Text(
            text = stringResource(Res.string.devices_this_device).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            letterSpacing = 0.3.sp,
        )
    }
}

// ─────────────────────────── Signed-in count pill ─────────────────────

@Composable
private fun SignedInCountPill(count: Int) {
    Surface(
        shape = CircleShape,
        color = HeroInk.wash(),
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(
                imageVector = ListenUpIcons.Devices,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(Res.string.devices_signed_in_count, count),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

// ─────────────────────────── Signing a device in ─────────────────────

@Composable
private fun SignInDeviceRow(
    availability: FeatureAvailability,
    onClick: () -> Unit,
) {
    SegmentedGroup {
        SettingRow(
            title = stringResource(Res.string.device_sign_in_row_title),
            subtitle = stringResource(Res.string.device_sign_in_row_text),
            icon = ListenUpIcons.KeyboardFilled,
            availability = availability,
            explainedAs = ExplainedName.SigningInDevice,
            anchor = SettingId.SIGN_IN_DEVICE,
            onClick = onClick,
        )
    }
}

// ─────────────────────────── Other Devices section ───────────────────

@Composable
private fun DevicesOtherSection(
    otherDevices: List<DeviceRow>,
    signingOut: Set<String>,
    nowMs: Long,
    onRevokeDevice: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    SectionGroup(
        label = stringResource(Res.string.devices_other_devices),
        modifier = modifier,
    ) {
        if (otherDevices.isEmpty()) {
            SectionSegment {
                Text(
                    text = stringResource(Res.string.devices_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md),
                )
            }
        } else {
            otherDevices.forEach { device ->
                SectionSegment {
                    DeviceRowItem(
                        device = device,
                        isSigningOut = device.sessionId in signingOut,
                        nowMs = nowMs,
                        onRevoke = { onRevokeDevice(device.sessionId) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceRowItem(
    device: DeviceRow,
    isSigningOut: Boolean,
    nowMs: Long,
    onRevoke: () -> Unit,
) {
    val visual = deviceVisualFor(device.glyph)

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(15.dp),
    ) {
        // Tinted icon tile
        TonalIconTile(
            icon = visual.icon,
            tone = visual.color.current,
            size = 52.dp,
        )

        // Device info
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = device.displayName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (device.secondary.isNotBlank()) {
                Text(
                    text = device.secondary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 1.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = relativeLastActive(device.lastUsedAt, nowMs),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 5.dp),
            )
        }

        // Trailing: loading or sign-out button
        val haptics = LocalHaptics.current
        if (isSigningOut) {
            ListenUpLoadingIndicatorSmall()
        } else {
            IconButton(
                onClick = {
                    haptics.press()
                    onRevoke()
                },
            ) {
                Icon(
                    imageVector = ListenUpIcons.Logout,
                    contentDescription = stringResource(Res.string.devices_sign_out_device),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ─────────────────────────── Note + Sign-out-all ─────────────────────

@Composable
private fun DevicesNoteRow(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = ListenUpIcons.Info,
            contentDescription = null,
            modifier = Modifier.size(17.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(Res.string.devices_note_sign_out_effect),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SignOutAllOthersButton(
    onClick: () -> Unit,
    isBusy: Boolean,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = Spacing.lg, vertical = 10.dp),
) {
    Button(
        onClick = onClick,
        enabled = !isBusy,
        modifier = modifier.landingHalo(SettingId.SIGN_OUT_OTHER_DEVICES, shape = CircleShape, isControl = !isBusy),
        colors =
            ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            ),
        contentPadding = contentPadding,
    ) {
        if (isBusy) {
            ListenUpLoadingIndicatorSmall()
        } else {
            Icon(
                imageVector = ListenUpIcons.Logout,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text =
                stringResource(
                    if (isBusy) Res.string.devices_signing_out_others else Res.string.devices_sign_out_all_others,
                ),
            fontWeight = FontWeight.Bold,
        )
    }
}
