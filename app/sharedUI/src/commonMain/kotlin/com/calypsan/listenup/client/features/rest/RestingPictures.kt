package com.calypsan.listenup.client.features.rest

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.Dp

/** The still pictures a resting screen moves about while a book plays. Each is made once, before it shows. */
internal data class RestingPictures(
    /** The book they are of. */
    val bookId: String,
    val cover: CoverPicture,
    val behind: Backdrop,
)

/** A cover turned down, with its corners cut. */
internal data class CoverPicture(
    /** One clear dot wider than the cover on every side: that keeps its edges smooth between two places. */
    val picture: ImageBitmap,
    val width: Dp,
    val height: Dp,
)

/** What moves behind the cover. */
internal sealed interface Backdrop {
    val picture: ImageBitmap

    /** Covers of other books. It repeats in all directions. */
    data class Wall(
        override val picture: ImageBitmap,
        val bookIds: Set<String>,
    ) : Backdrop

    /** The colours of the cover in front, for a library too small for a wall. */
    data class Ground(
        override val picture: ImageBitmap,
    ) : Backdrop
}

/** Makes the pictures of a resting screen. */
internal fun interface RestingPainter {
    /**
     * The pictures for [book]. It always comes back within seconds, whatever the network does, and with null only where
     * there is no memory for them.
     *
     * @param behind What is behind the book before it, and stays when [book] isn't in it.
     */
    suspend fun paint(
        book: RestingBook,
        behind: Backdrop?,
    ): RestingPictures?
}
