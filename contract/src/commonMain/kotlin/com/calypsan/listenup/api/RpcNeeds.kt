package com.calypsan.listenup.api

import com.calypsan.listenup.api.dto.ServerFeature

/** Services that came after the oldest server considered, with what a server must support to have them at all. */
private val SERVICES: Map<String, ServerFeature> =
    mapOf(
        "BookRatingService" to ServerFeature.BOOK_RATINGS,
        "HardcoverService" to ServerFeature.HARDCOVER,
        "MatchingService" to ServerFeature.MATCHING,
        "NotificationService" to ServerFeature.NOTIFICATIONS,
        "OrganizeService" to ServerFeature.ORGANIZE_FILES,
        "ReadingOrderService" to ServerFeature.READING_ORDERS,
    )

/** Methods that came after the service they are in. */
private val METHODS: Map<String, ServerFeature> =
    mapOf(
        "AdminSettingsService.clearHardcoverApiToken" to ServerFeature.RATING_SOURCES,
        "AdminSettingsService.getHardcoverSource" to ServerFeature.RATING_SOURCES,
        "AdminSettingsService.getRatingSources" to ServerFeature.RATING_SOURCES,
        "AdminSettingsService.setHardcoverApiToken" to ServerFeature.RATING_SOURCES,
        "AdminSettingsService.setHardcoverMetadataEnabled" to ServerFeature.RATING_SOURCES,
        "AdminSettingsService.setRatingSourceEnabled" to ServerFeature.RATING_SOURCES,
        "AuthServiceAuthed.decideDeviceSignIn" to ServerFeature.DEVICE_SIGN_IN,
        "AuthServiceAuthed.findDeviceSignIn" to ServerFeature.DEVICE_SIGN_IN,
        "AuthServiceAuthed.revokeOtherSessions" to ServerFeature.SIGN_OUT_OTHER_DEVICES,
        "AuthServicePublic.collectDeviceSignIn" to ServerFeature.DEVICE_SIGN_IN,
        "AuthServicePublic.observeDeviceSignIn" to ServerFeature.DEVICE_SIGN_IN,
        "AuthServicePublic.requestDeviceSignIn" to ServerFeature.DEVICE_SIGN_IN,
        "BookRatingService.checkExternalRatings" to ServerFeature.CHECK_OUTSIDE_RATINGS,
        "BookService.deleteBook" to ServerFeature.DELETE_BOOK,
        "BookService.setBookTierLabels" to ServerFeature.TIER_LABELS,
        "ContributorService.countVirtualVoiceBooks" to ServerFeature.NARRATED_BY_AI,
        "ContributorService.markVirtualVoiceBooks" to ServerFeature.NARRATED_BY_AI,
        "GenreService.listMergeReceipts" to ServerFeature.UNDO_MERGE,
        "GenreService.undoGenreMerge" to ServerFeature.UNDO_MERGE,
        "ProfileService.getMyPin" to ServerFeature.PROFILE_PIN,
        "ProfileService.setMyPin" to ServerFeature.PROFILE_PIN,
        "ReadingOrderService.addBookToReadingOrder" to ServerFeature.EDIT_READING_ORDER,
        "ReadingOrderService.addReadingOrderPart" to ServerFeature.READING_ORDER_PARTS,
        "ReadingOrderService.changeReadingOrderPart" to ServerFeature.READING_ORDER_PARTS,
        "ReadingOrderService.markReadingOrderPart" to ServerFeature.READING_ORDER_PARTS,
        "ReadingOrderService.removeReadingOrderEntry" to ServerFeature.EDIT_READING_ORDER,
        "ReadingOrderService.reorderReadingOrder" to ServerFeature.EDIT_READING_ORDER,
        "ReadingOrderService.restoreReadingOrderPart" to ServerFeature.READING_ORDER_PARTS,
        "ScannerService.dismissScanIssue" to ServerFeature.SCAN_ISSUES,
        "ScannerService.listScanIssues" to ServerFeature.SCAN_ISSUES,
        "SeriesService.createSeries" to ServerFeature.SUB_SERIES,
        "SeriesService.listMergeReceipts" to ServerFeature.UNDO_MERGE,
        "SeriesService.reorderChildSeries" to ServerFeature.SUB_SERIES,
        "SeriesService.setSeriesParent" to ServerFeature.SUB_SERIES,
        "SeriesService.undoSeriesMerge" to ServerFeature.UNDO_MERGE,
    )

/**
 * What a server must support to know [method] of [service], both by their plain names, or null when every server does.
 *
 * `WhatClientsSendTest` keeps this in step with the record of what clients send.
 */
fun rpcNeeds(
    service: String,
    method: String,
): ServerFeature? = METHODS["$service.$method"] ?: SERVICES[service]
