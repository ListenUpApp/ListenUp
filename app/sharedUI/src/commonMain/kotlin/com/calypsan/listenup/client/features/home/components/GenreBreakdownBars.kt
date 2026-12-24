package com.calypsan.listenup.client.features.home.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.calypsan.listenup.client.design.text.LayoutEnd
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.util.isLargeFontScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.domain.GenreShare
import com.calypsan.listenup.client.presentation.home.genreShareBars
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_percent
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.shape.CircleShape

/**
 * Genre breakdown showing top genres with progress bars.
 *
 * Displays up to 3 [GenreShare] entries with a horizontal bar scaled relative
 * to the genre with the most listening seconds.
 *
 * @param genres List of genres with listening seconds (pre-sorted, max 3)
 * @param modifier Modifier from parent
 */
@Composable
fun GenreBreakdownBars(
    genres: List<GenreShare>,
    modifier: Modifier = Modifier,
) {
    // Percentages come from the shared projection — a share of the genres SHOWN, so the bars sum
    // to roughly 100. The web client reads the same function.
    val bars = genreShareBars(genres)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        bars.forEach { bar ->
            GenreBar(
                genreName = bar.genreName,
                fraction = bar.percent / PERCENT_SCALE,
                percent = bar.percent,
            )
        }
    }
}

/** One genre: its name, its share as a bar and as a number. Large text puts the bar on a line of its own. */
@Composable
private fun GenreBar(
    genreName: String,
    fraction: Float,
    percent: Int,
    modifier: Modifier = Modifier,
) {
    if (isLargeFontScale()) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GenreName(genreName, Modifier.weight(1f))
                GenrePercent(percent)
            }
            ShareBar(fraction, Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GenreName(genreName, Modifier.width(120.dp))
            ShareBar(fraction, Modifier.weight(1f))
            GenrePercent(percent, Modifier.width(40.dp))
        }
    }
}

@Composable
private fun GenreName(
    name: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = name,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
private fun GenrePercent(
    percent: Int,
    modifier: Modifier = Modifier,
) {
    Text(
        text = stringResource(Res.string.common_percent, percent),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
        textAlign = TextAlign.LayoutEnd,
    )
}

@Composable
private fun ShareBar(
    fraction: Float,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .height(10.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction)
                .height(10.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}

/** Percent-to-fraction divisor for the share bar's width. */
private const val PERCENT_SCALE = 100f
