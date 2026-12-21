package com.calypsan.listenup.client.presentation.home

import com.calypsan.listenup.client.domain.model.ContinueListeningBook

/**
 * Whether this Also-in-progress card needs a connection it does not have: the device or
 * the server is out of reach and none of the book is on this device. The card stays tappable; Book Detail explains.
 */
fun ContinueListeningBook.needsConnection(connectivity: HomeConnectivity): Boolean =
    connectivity != HomeConnectivity.Online && !isDownloaded

/**
 * How many Up next cards to draw in a row with room for [cardsThatFit]. They come first, but leave at least one place
 * for a book in progress when there is one: three cards must not push out the book in the player.
 */
fun upNextPlaces(
    cardsThatFit: Int,
    upNext: Int,
    inProgress: Int,
): Int = minOf(upNext, if (inProgress > 0) cardsThatFit - 1 else cardsThatFit).coerceAtLeast(0)

private const val GROUP_DIGITS = 3

/** "1,280": a whole count with its thousands grouped, as the first-sync strip writes it. */
fun groupedCount(count: Int): String =
    count
        .toString()
        .reversed()
        .chunked(GROUP_DIGITS)
        .joinToString(",")
        .reversed()
