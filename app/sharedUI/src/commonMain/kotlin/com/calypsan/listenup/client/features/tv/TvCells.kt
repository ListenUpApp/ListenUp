package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.calypsan.listenup.client.design.components.ContributorPhotoCircle
import com.calypsan.listenup.client.design.components.avatarInitials
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Contributor
import com.calypsan.listenup.client.features.nowplaying.spokenDuration
import com.calypsan.listenup.client.presentation.library.BookCardStatus
import com.calypsan.listenup.domain.BookProgress
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_detail_finished
import listenup.composeapp.generated.resources.book_time_left
import listenup.composeapp.generated.resources.series_book_number
import listenup.composeapp.generated.resources.tv_book_and_series
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.milliseconds

/** What a cover says about somebody's listening. Nothing for a book they haven't begun. */
internal sealed interface TvMark {
    data object Finished : TvMark

    /** They are partway through it. */
    data class Started(
        val fraction: Float,
        val leftMs: Long,
    ) : TvMark
}

/** The line under a book's title. */
internal sealed interface TvUnder {
    /** Whatever else there is to say, as it stands. */
    data class Words(
        val text: String,
    ) : TvUnder

    /** Its place in a series, which is named where the page doesn't name it. */
    data class Place(
        val number: String,
        val series: String? = null,
    ) : TvUnder
}

/** A book among others on a page. */
internal data class TvCell(
    val book: TvBook,
    val under: TvUnder?,
    val mark: TvMark? = null,
)

internal fun BookListItem.onTelevision(): TvBook =
    TvBook(
        id = id.value,
        title = title,
        authors = authorNames.ifBlank { null },
        coverPath = coverPath,
        coverHash = coverHash,
    )

internal fun BookCardStatus.mark(): TvMark? =
    when (this) {
        is BookCardStatus.NotStarted -> null
        is BookCardStatus.InProgress -> TvMark.Started(fraction = fraction, leftMs = timeLeftMs)
        is BookCardStatus.Finished -> TvMark.Finished
    }

internal fun BookProgress.InProgress.mark(): TvMark = TvMark.Started(fraction = fraction, leftMs = remainingMs)

/** The room a cover this large takes with the words under it. */
@Composable
internal fun cellHeight(size: Dp): Dp = size + captionHeight()

@Composable
internal fun BookCell(
    cell: TvCell,
    size: Dp,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val under =
        when (val line = cell.under) {
            null -> {
                null
            }

            is TvUnder.Words -> {
                line.text
            }

            is TvUnder.Place -> {
                if (line.series == null) {
                    stringResource(Res.string.series_book_number, line.number)
                } else {
                    stringResource(Res.string.tv_book_and_series, line.number, line.series)
                }
            }
        }
    val listened =
        when (val mark = cell.mark) {
            null -> null
            TvMark.Finished -> stringResource(Res.string.book_detail_finished)
            is TvMark.Started -> stringResource(Res.string.book_time_left, spokenDuration(mark.leftMs.milliseconds))
        }
    RowItem(
        spoken = listOfNotNull(cell.book.title, under, listened).joinToString(),
        onClick = onClick,
        modifier = modifier,
        width = size,
        picture = { isFocused ->
            TvCover(cell.book, size = size, isFocused = isFocused) {
                when (val mark = cell.mark) {
                    null -> {}

                    TvMark.Finished -> {
                        FinishedTick()
                    }

                    is TvMark.Started -> {
                        CoverBar(mark.fraction)
                    }
                }
            }
        },
        caption = { isFocused -> CellCaption(title = cell.book.title, under = under, isFocused = isFocused) },
    )
}

/** Every title is there, quietly, and the one with the focus in full. */
@Composable
internal fun CellCaption(
    title: String,
    under: String?,
    isFocused: Boolean,
) {
    if (isFocused) {
        Caption(title, under)
    } else {
        Caption(
            title = title,
            under = under,
            isQuiet = true,
            titleLines = 1,
            titleStyle = TvText.small.copy(fontWeight = FontWeight.SemiBold),
        )
    }
}

@Composable
private fun BoxScope.FinishedTick() {
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .align(Alignment.BottomEnd)
                .padding(6.dp)
                .size(28.dp)
                .background(MaterialTheme.colorScheme.surface, CircleShape),
    ) {
        Icon(
            imageVector = ListenUpIcons.Check,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** On the page of whoever it shows. */
private val PersonPhotoSize = 66.dp

/** An author's or a narrator's photo, or their initials where there is none. */
@Composable
internal fun PersonPhoto(
    person: Contributor,
    size: Dp = PersonPhotoSize,
) {
    ContributorPhotoCircle(
        contributorId = person.id.value,
        imagePath = person.imagePath,
        frame = person.imageFrame,
        size = size,
        modifier = Modifier.clearAndSetSemantics {},
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.matchParentSize().background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            Text(
                text = avatarInitials(person.name),
                style = if (size < LARGE_PHOTO) TvText.small else TvText.head,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

private val LARGE_PHOTO = 50.dp

/** Whether the words are so large that pages give up something to them. */
@Composable
internal fun isLargeText(): Boolean = LocalDensity.current.fontScale > LARGE_TEXT
