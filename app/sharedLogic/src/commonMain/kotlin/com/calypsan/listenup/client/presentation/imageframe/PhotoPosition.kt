package com.calypsan.listenup.client.presentation.imageframe

import com.calypsan.listenup.api.dto.image.ImageFrame
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.core.error.ErrorBus

/**
 * The position a form being saved has [chosen] for its photo, on a server whose [framing] may have gone since it was
 * chosen. The server then centers the photo; the rest of the form is still saved, and [reportLoss] says so.
 */
internal class PhotoPosition(
    private val chosen: ImageFrame?,
    framing: FeatureAvailability,
) {
    /** What to save: [chosen], or nothing where the server can't keep it. */
    val kept: ImageFrame? = chosen.takeIf { framing.isAvailable }

    /** Tells the user, once the form is saved, that the position they chose wasn't. */
    fun reportLoss(errorBus: ErrorBus) {
        if (chosen != null && kept == null) errorBus.emit(TransportError.PhotoPositionNotKept())
    }
}
