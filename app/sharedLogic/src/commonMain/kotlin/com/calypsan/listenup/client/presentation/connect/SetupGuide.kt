package com.calypsan.listenup.client.presentation.connect

/**
 * Where someone without a server learns to set one up, short enough to type from a television. The site forwards it to
 * the guide, wherever that lives, so installed apps keep working when the guide moves.
 */
const val SETUP_GUIDE_ADDRESS: String = "listenup.audio/setup"

/** [SETUP_GUIDE_ADDRESS] as a link, for browsers and QR codes: a phone's camera needs the scheme to see one. */
const val SETUP_GUIDE_URL: String = "https://$SETUP_GUIDE_ADDRESS"
