package com.calypsan.listenup.api.dto

private const val V0_9_1 = "0.9.1"
private const val V0_9_2 = "0.9.2"
private const val V0_9_4 = "0.9.4"
private const val V0_9_6 = "0.9.6"
private const val V0_9_7 = "0.9.7"
private const val V0_9_9 = "0.9.9"
private const val V0_9_21 = "0.9.21"

/**
 * One thing a client offers that a server older than the feature can't do. A client offers it only while the
 * connected server supports it: an older server ignores a field or a parameter it doesn't know and still answers
 * "success", and refuses or never answers a method it doesn't have.
 *
 * A server lists the [wireKey] of every entry in [ServerInfo.features], so declare an entry in the same change that
 * makes the server do it. Once a server that has it is released, an entry never comes to mean more: what is added to
 * it later needs an entry of its own. [since] is only for what was released before servers advertised: a new entry
 * leaves it out.
 *
 * What makes each new field, parameter and method choose one is `WhatClientsSendTest`.
 *
 * @property wireKey the key in [ServerInfo.features]. Never changes once released.
 * @property since the first released server version that has it, for a server too old to advertise.
 */
enum class ServerFeature(
    val wireKey: String,
    val since: String? = null,
) {
    /** The notification list's settings, and marking notifications read on every device. */
    NOTIFICATIONS("notifications", since = V0_9_1),

    /** Holding newly scanned books back until an admin releases them. */
    HOLD_NEW_BOOKS("holdNewBooks", since = V0_9_2),

    /** Part and book headings above chapters. */
    CHAPTER_HEADINGS("chapterHeadings", since = V0_9_2),

    /** Naming a book's own words for "book" and "part". */
    TIER_LABELS("tierLabels", since = V0_9_2),

    /** Deleting a book and its files. */
    DELETE_BOOK("deleteBook", since = V0_9_2),

    /** Moving the library's files into a chosen folder layout. */
    ORGANIZE_FILES("organizeFiles", since = V0_9_2),

    /** The list of problems the last scans ran into, and dismissing them. */
    SCAN_ISSUES("scanIssues", since = V0_9_2),

    /** Uploading books. Goes over HTTP ([com.calypsan.listenup.api.UploadRoutePaths]), not RPC. */
    UPLOAD_BOOKS("uploadBooks", since = V0_9_2),

    /** Saying on which day a book was finished. */
    FINISH_DAY("finishDay", since = V0_9_4),

    /** Remembering that a book's speed or volume boost was chosen for that book. */
    BOOK_SPEED_AND_BOOST("bookSpeedAndBoost", since = V0_9_4),

    /** Rating a book, and refreshing the ratings from elsewhere. */
    BOOK_RATINGS("bookRatings", since = V0_9_6),

    /** Linking a Hardcover account, and everything that syncs with it. */
    HARDCOVER("hardcover", since = V0_9_6),

    /** An admin choosing where outside ratings and metadata come from, the Hardcover token included. */
    RATING_SOURCES("ratingSources", since = V0_9_6),

    /** Signing out every other device at once. */
    SIGN_OUT_OTHER_DEVICES("signOutOtherDevices", since = V0_9_6),

    /** Undoing a merge of genres or of series. */
    UNDO_MERGE("undoMerge", since = V0_9_6),

    /** Saying on which day a book was started. */
    START_DAY("startDay", since = V0_9_7),

    /** Which country's Audible store metadata comes from. */
    METADATA_REGION("metadataRegion", since = V0_9_7),

    /** Finding a match for a book or a person, reviewing it, applying it and undoing it. */
    MATCHING("matching", since = V0_9_7),

    /** Making, renaming, deleting and following reading orders. Changing what is in one: [EDIT_READING_ORDER]. */
    READING_ORDERS("readingOrders", since = V0_9_7),

    /** Series within a series. */
    SUB_SERIES("subSeries", since = V0_9_7),

    /** Checking a book's outside ratings and watching the check run. */
    CHECK_OUTSIDE_RATINGS("checkOutsideRatings", since = V0_9_7),

    /** Choosing which part of a contributor's photo or an avatar shows. */
    IMAGE_FRAMING("imageFraming", since = V0_9_9),

    /** Dismissing Home's card for a finished book on every device. */
    DISMISS_FINISHED_CARD("dismissFinishedCard", since = V0_9_9),

    /** The bedtime hours. */
    BEDTIME("bedtime", since = V0_9_21),

    /** Choosing the time zone listening days are counted in. */
    STATS_TIME_ZONE("statsTimeZone", since = V0_9_21),

    /** Turning the default sleep timer off again. */
    DEFAULT_SLEEP_TIMER_OFF("defaultSleepTimerOff", since = V0_9_21),

    /** Adding, removing and moving the books in a reading order. Its methods changed in 0.9.21. */
    EDIT_READING_ORDER("editReadingOrder", since = V0_9_21),

    /**
     * Undoing a jump into a finished book. A server without it takes the finish that is put back for a second one, and
     * nothing removes that again.
     */
    UNDO_RELISTEN("undoRelisten"),

    /** Part of a book as an entry in a reading order: making, changing, marking and playing one. */
    READING_ORDER_PARTS("readingOrderParts"),

    /**
     * Adding a book from outside a reading order's series. It goes over the same call as any other book, which an older
     * server refuses, so whoever adds one has to ask for this.
     */
    READING_ORDER_GUESTS("readingOrderGuests"),

    /** Keeping a PIN on the account, which opens its profile on a shared device. */
    PROFILE_PIN("profilePin"),

    /** Signing a device in by approving the code it shows on another one. */
    DEVICE_SIGN_IN("deviceSignIn"),

    /** Marking a book as narrated by AI, and turning a "Virtual Voice" contributor's books into such books. */
    NARRATED_BY_AI("narratedByAi"),

    /** Choosing by hand whether the chapter that opens a part is shown as the part's header ([PartOpening]). */
    PART_OPENING("partOpening"),
}
