package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.ReadingOrderError

/** Whether the reader can put this right by typing another name. */
internal val AppError.isAboutTheName: Boolean
    get() = this is ReadingOrderError.InvalidName || this is ReadingOrderError.NameAlreadyExists
