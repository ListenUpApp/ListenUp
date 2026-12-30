package com.calypsan.listenup.client.design.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.calypsan.listenup.api.dto.image.ImageFrame
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.presentation.profiles.FacePhoto
import com.calypsan.listenup.client.presentation.profiles.ProfileFace
import com.calypsan.listenup.client.domain.model.CachedUserProfile
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.util.SharedIdentityPalette
import com.calypsan.listenup.client.design.image.FramedAlignment
import com.calypsan.listenup.client.design.image.FramedCrop
import com.calypsan.listenup.client.design.image.rememberZoomedSizeResolver
import com.calypsan.listenup.client.design.image.withoutCrossfadeWhenFramed
import com.calypsan.listenup.client.domain.repository.ImageRepository
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.UserProfileRepository
import com.calypsan.listenup.core.IODispatcher
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.withContext
import kotlin.uuid.Uuid
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.compose.koinInject

private val logger = KotlinLogging.logger {}

/**
 * Avatar render size variants used across the app.
 *
 * [fontSize] is expressed in sp but sized to match the circle diameter so that
 * initials never overflow the circle at large accessibility font scales.
 * (Internal rendering uses [LocalDensity] to derive a physical-pixel font size —
 * see [InitialsAvatar].)
 */
enum class AvatarSize(
    val dp: Dp,
    val fontSize: TextUnit,
) {
    Mini(20.dp, 9.sp),

    // A face in a row's stack of readers, sitting between a list row's title and its length.
    Compact(24.dp, 10.sp),
    Small(32.dp, 12.sp),
    Medium(48.dp, 16.sp),

    // A person among several to choose from.
    Tile(72.dp, 24.sp),
    Large(96.dp, 28.sp),

    // One person on a screen of their own, seen from across a room.
    Hero(120.dp, 46.sp),
}

/**
 * The canonical avatar composable for the entire app.
 *
 * Resolves the user profile reactively via [UserProfileRepository.observeProfile] and
 * renders with a defensive cascade:
 *  1. Image avatar — loaded from local [ImageStorage] with disk + memory cache enabled.
 *     Falls back to an initials circle if the file has not yet been downloaded.
 *  2. Initials — the circle background is a stable per-user color derived from the user id
 *     (`stableColorForUserId`). Initials are derived from [CachedUserProfile.displayName].
 *     Renders `"?"` when the name is blank.
 *  3. Loading placeholder — [MaterialTheme.colorScheme.surfaceVariant] circle shown while
 *     the profile is not yet in the local cache. Never silent grey.
 *
 * Fixes the legacy "every render = HTTP request" bug in [ClickableUserAvatar] by preferring
 * local storage and enabling Coil's memory and disk caches.
 *
 * @param userId Unique identifier for the user. Used to load the profile and as the Coil
 *   cache key for avatar images.
 * @param size Render size variant. Defaults to [AvatarSize.Medium].
 * @param modifier Applied to the outermost container.
 * @param onClick When non-null, wraps the avatar in a clickable modifier.
 * @param fallbackName The name the initials come from while the profile is not cached.
 * @param covered How much of the circle's start and end edges an overlapping neighbour hides, as in a stack of
 *   faces. The initials sit in the part left showing and shrink only as far as they must to fit it.
 */
@Composable
fun UserAvatar(
    userId: String,
    size: AvatarSize = AvatarSize.Medium,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    fallbackName: String? = null,
    covered: AvatarCover = AvatarCover.None,
) {
    val haptics = LocalHaptics.current
    val baseModifier =
        modifier
            .size(size.dp)
            .clip(CircleShape)
            .let { clipped ->
                if (onClick != null) {
                    clipped.clickable {
                        haptics.press()
                        onClick()
                    }
                } else {
                    clipped
                }
            }

    when (val state = rememberUserAvatarState(userId, fallbackName)) {
        UserAvatarUiState.Loading -> {
            LoadingPlaceholder(modifier = baseModifier)
        }

        is UserAvatarUiState.Image -> {
            LocalImageAvatar(
                localPath = state.localPath,
                cacheKey = state.cacheKey,
                contentDescription = state.contentDescription,
                frame = state.frame,
                modifier = baseModifier,
            )
        }

        is UserAvatarUiState.Initials -> {
            InitialsAvatar(
                initials = state.initials,
                color = state.color,
                size = size,
                covered = covered,
                modifier = baseModifier,
            )
        }
    }
}

@Composable
internal fun rememberUserAvatarState(
    userId: String,
    fallbackName: String? = null,
): UserAvatarUiState {
    val repo: UserProfileRepository = koinInject()
    val imageStorage: ImageStorage = koinInject()
    val imageRepository: ImageRepository = koinInject()
    // Remembered per user: a flow built in composition is a new flow on every recomposition, and
    // collecting a new flow re-subscribes the Room query each time.
    val profileFlow = remember(repo, userId) { repo.observeProfile(userId) }
    val profile by profileFlow.collectAsStateWithLifecycle(initialValue = null)

    // Re-check disk presence whenever the profile's avatar version changes or a download lands, so
    // the avatar flips from initials to the real photo the moment the file appears — no revisit,
    // no manual refresh. Keying on avatarUpdatedAt (profile.updatedAt) also re-checks after a
    // synced avatar change.
    var downloadTick by remember(userId) { mutableIntStateOf(0) }
    // A file-system stat, so it runs on IO rather than in composition. Null until it answers; reset
    // per user so one person's answer is never shown against another's avatar. A re-check keeps the
    // previous answer until the new one lands, so a synced change does not flicker the photo.
    var hasLocalAvatar by remember(userId) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(userId, profile?.updatedAt, downloadTick) {
        hasLocalAvatar = withContext(IODispatcher) { imageStorage.userAvatarExists(userId) }
    }

    // Persist an image avatar we don't have on disk yet — and re-run when the synced avatarUpdatedAt
    // changes — so it renders the real photo (not initials) everywhere it appears (feeds,
    // leaderboards) and survives offline, without first visiting the user's profile. A real download
    // bumps the tick, re-checking presence so the Image state renders.
    LaunchedEffect(userId, profile?.avatarType, profile?.updatedAt) {
        if (profile?.avatarType == "image") {
            when (val result = imageRepository.downloadUserAvatar(userId, forceRefresh = false)) {
                is AppResult.Success -> {
                    if (result.data) downloadTick++
                }

                is AppResult.Failure -> {
                    // Non-fatal: the avatar just keeps showing initials. Log at debug so a genuinely
                    // stuck download is diagnosable instead of silently swallowed. (AppResult already
                    // folded the failure; there is no exception/cancellation to re-raise here.)
                    logger.debug {
                        "Avatar download for $userId failed: [${result.error.code}] ${result.error.debugInfo ?: "no debug info"}"
                    }
                }
            }
        }
    }

    return remember(userId, profile, fallbackName, hasLocalAvatar) {
        userAvatarUiState(
            profile = profile,
            hasLocalAvatar = hasLocalAvatar,
            localPath = imageStorage.getUserAvatarPath(userId),
            userId = userId,
            fallbackName = fallbackName,
        )
    }
}

/**
 * A resolved local avatar image, ready to render.
 *
 * @property localPath Absolute path to the avatar file in local storage.
 * @property cacheKey Coil memory/disk cache key, versioned on the profile's avatar-update time so a
 *   re-uploaded avatar re-decodes instead of serving a stale bitmap.
 * @property contentDescription Accessibility description for the image.
 * @property frame How the photo sits in its circle or scallop; null is the centre crop.
 */
data class UserAvatarImage(
    val localPath: String,
    val cacheKey: String,
    val contentDescription: String,
    val frame: ImageFrame? = null,
)

/**
 * Reactively resolves a user's avatar image exactly the way the canonical [UserAvatar] does —
 * observing `public_profiles`, fetching the image on first sight, and re-checking disk presence
 * when the synced avatar changes or a download completes — but hands the image back so callers can
 * render their own initials/loading chrome (the profile scallop screens).
 *
 * Returns `null` while there is no image to show (auto avatar, or an image not yet downloaded), so
 * the caller renders its own fallback. Flips to a non-null [UserAvatarImage] in real time the moment
 * the avatar downloads or a synced change lands — no revisit, no manual refresh. Whenever a user has
 * a profile image, this resolves it, so callers show the photo rather than initials.
 */
@Composable
fun rememberUserAvatarImage(userId: String): UserAvatarImage? =
    when (val state = rememberUserAvatarState(userId)) {
        is UserAvatarUiState.Image -> {
            UserAvatarImage(
                localPath = state.localPath,
                cacheKey = state.cacheKey,
                contentDescription = state.contentDescription,
                frame = state.frame,
            )
        }

        UserAvatarUiState.Loading, is UserAvatarUiState.Initials -> {
            null
        }
    }

// ---------------------------------------------------------------------------
// Internal rendering helpers
// ---------------------------------------------------------------------------

@Composable
private fun LocalImageAvatar(
    localPath: String,
    cacheKey: String,
    contentDescription: String?,
    frame: ImageFrame?,
    modifier: Modifier,
    onError: () -> Unit = {},
) {
    val context = LocalPlatformContext.current
    val [constraints, zoomedSize] = rememberZoomedSizeResolver(frame)
    AsyncImage(
        model =
            ImageRequest
                .Builder(context)
                .data(localPath)
                .size(zoomedSize)
                .memoryCacheKey(cacheKey)
                .diskCacheKey(cacheKey)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .crossfade(true)
                .withoutCrossfadeWhenFramed(frame)
                .build(),
        contentDescription = contentDescription,
        modifier = modifier.then(constraints),
        contentScale = FramedCrop(frame),
        alignment = FramedAlignment(frame),
        onError = { onError() },
    )
}

/** [NamedAvatar] for one of the people on this device, with the photo the device keeps of them. */
@Composable
internal fun NamedAvatar(
    face: ProfileFace,
    modifier: Modifier = Modifier,
    size: AvatarSize = AvatarSize.Large,
) = NamedAvatar(userId = face.userId, name = face.name, modifier = modifier, size = size, photo = face.photo)

/**
 * Someone's face from their name alone, in the colour they have everywhere else, or from a [photo] that is at hand.
 * For screens with nobody signed in, where there is no library to look one up in; anywhere else, use [UserAvatar].
 */
@Composable
internal fun NamedAvatar(
    userId: String,
    name: String,
    modifier: Modifier = Modifier,
    size: AvatarSize = AvatarSize.Large,
    photo: FacePhoto? = null,
) {
    // The name stands beside it wherever it is used.
    val circle = modifier.size(size.dp).clip(CircleShape).clearAndSetSemantics {}
    var isUnreadable by remember(photo) { mutableStateOf(false) }
    if (photo != null && !isUnreadable) {
        LocalImageAvatar(
            localPath = photo.path,
            cacheKey = photo.version,
            contentDescription = null,
            frame = photo.frame,
            // Plain until it is read: initials would only flash by.
            modifier = circle.background(MaterialTheme.colorScheme.surfaceVariant),
            onError = { isUnreadable = true },
        )
        return
    }
    InitialsAvatar(
        initials = avatarInitials(name),
        color = stableColorForUserId(userId),
        size = size,
        covered = AvatarCover.None,
        modifier = circle,
    )
}

@Composable
private fun InitialsAvatar(
    initials: String,
    color: Color,
    size: AvatarSize,
    covered: AvatarCover,
    modifier: Modifier,
) {
    // Derive font size from physical pixels so the text stays inside the circle
    // regardless of the user's font-scale setting. ~38% of diameter is a good fit.
    val derivedFontSize = with(LocalDensity.current) { (size.dp.toPx() * 0.38f).toSp() }

    Box(
        modifier = modifier.background(color, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (covered == AvatarCover.None) {
            Text(
                text = initials,
                color = Color.White,
                fontSize = derivedFontSize,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        } else {
            // Centred, the initials would lose a letter under the neighbour: they sit in what is left showing, 1 dp
            // clear of the neighbour's edge and of the circle's own curve, and shrink until they fit there.
            Text(
                text = initials,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                // The theme's body line height (24sp) would fill a 24dp circle and read as overflow to autoSize.
                lineHeight = 1.em,
                maxLines = 1,
                autoSize =
                    TextAutoSize.StepBased(
                        minFontSize = derivedFontSize * MIN_COVERED_SCALE,
                        maxFontSize = derivedFontSize,
                        stepSize = COVERED_STEP,
                    ),
                modifier =
                    Modifier.padding(
                        start = covered.start + UNCOVERED_MARGIN,
                        end = covered.end + UNCOVERED_MARGIN,
                    ),
            )
        }
    }
}

/**
 * How much of an avatar's [start] and [end] edges something drawn over it hides, as a neighbour does in a stack of
 * overlapping faces. [None] for an avatar nothing overlaps.
 */
@Immutable
data class AvatarCover(
    val start: Dp = 0.dp,
    val end: Dp = 0.dp,
) {
    /** Holds [None]. */
    companion object {
        /** Nothing covers the avatar: its initials are centred in the whole circle. */
        val None = AvatarCover()
    }
}

/** The gap the initials keep from a covering neighbour's edge and from the circle's own curve. */
private val UNCOVERED_MARGIN = 1.dp

/** How far covered initials may shrink to fit the part of the circle left showing. */
private const val MIN_COVERED_SCALE = 0.5f

private val COVERED_STEP = 0.25.sp

@Composable
private fun LoadingPlaceholder(modifier: Modifier) {
    Box(modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant, CircleShape))
}

// ---------------------------------------------------------------------------
// Internal utilities (no external callers — logic inlined at each call site)
// ---------------------------------------------------------------------------

// ---------------------------------------------------------------------------
// Internal utilities
// ---------------------------------------------------------------------------

/**
 * Stable avatar color derived from [userId] using a cross-platform stable UUID hash.
 *
 * Uses [Uuid.toLongs] for a fully cross-platform stable hash. Falls back gracefully
 * when [userId] is not a valid UUID.
 */
internal fun stableColorForUserId(userId: String): Color {
    val index =
        try {
            Uuid.parse(userId).toLongs { msb, _ -> msb.hashCode() }.mod(SharedIdentityPalette.size)
        } catch (_: IllegalArgumentException) {
            userId.length.mod(SharedIdentityPalette.size)
        }
    return SharedIdentityPalette[index]
}

// ---------------------------------------------------------------------------
// Resolved UI state — computed off the recomposition hot path
// ---------------------------------------------------------------------------

/** Resolved render state for [UserAvatar], computed off the recomposition hot path. */
internal sealed interface UserAvatarUiState {
    /** Profile not yet in the local cache — show the neutral loading circle. */
    data object Loading : UserAvatarUiState

    /** A downloaded avatar image exists locally. */
    data class Image(
        val localPath: String,
        val cacheKey: String,
        val contentDescription: String,
        /** How the photo sits in its circle or scallop; null is the centre crop. */
        val frame: ImageFrame? = null,
    ) : UserAvatarUiState

    /** No local image (auto type, or image not yet downloaded) — render initials. */
    data class Initials(
        val initials: String,
        val color: Color,
    ) : UserAvatarUiState
}

/**
 * Derive up-to-two-letter initials from a display name. Returns `"?"` when blank.
 */
internal fun avatarInitials(displayName: String): String =
    displayName
        .trim()
        .split("\\s+".toRegex())
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("") { it.first().uppercase() }
        .ifBlank { "?" }

/**
 * Pure mapping from a profile + local-avatar presence to the render state. No Compose/IO.
 *
 * [fallbackName] lets a caller render initials for a user that has no cached public profile —
 * a pending registrant never gets a server-side profile row, so without this the avatar would be
 * stuck on the indefinite loading circle. Active users (profile present) ignore it.
 *
 * [hasLocalAvatar] is null until the disk check, which runs off the main thread, has answered. An
 * image avatar waits on the placeholder for it rather than flashing initials it is about to replace.
 */
internal fun userAvatarUiState(
    profile: CachedUserProfile?,
    hasLocalAvatar: Boolean?,
    localPath: String,
    userId: String,
    fallbackName: String? = null,
): UserAvatarUiState =
    when {
        profile == null && !fallbackName.isNullOrBlank() -> {
            UserAvatarUiState.Initials(
                initials = avatarInitials(fallbackName),
                color = stableColorForUserId(userId),
            )
        }

        profile == null -> {
            UserAvatarUiState.Loading
        }

        profile.avatarType == "image" && hasLocalAvatar == null -> {
            UserAvatarUiState.Loading
        }

        profile.avatarType == "image" && hasLocalAvatar == true -> {
            UserAvatarUiState.Image(
                localPath = localPath,
                // Version the key on the profile's updatedAt: the server bumps it on avatar upload,
                // so a re-uploaded avatar gets a fresh key and Coil re-decodes the new local file
                // instead of serving the stale cached bitmap.
                cacheKey = "$userId-avatar-${profile.updatedAt}",
                contentDescription = profile.displayName.ifBlank { "User avatar" },
                frame = profile.avatarFrame,
            )
        }

        else -> {
            UserAvatarUiState.Initials(
                initials = avatarInitials(profile.displayName),
                color = stableColorForUserId(userId),
            )
        }
    }
