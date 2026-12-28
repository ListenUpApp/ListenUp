package com.calypsan.listenup.client.device

import com.calypsan.listenup.api.dto.auth.DeviceInfo

/**
 * The name to show for a device, or null when nothing is known about it. Every screen that names a device asks here.
 *
 * In order: the [givenName] a listener chose, the [systemName] the device goes by, its [model], the browser in words
 * ("Firefox on Linux"), then its [platform]. A [systemName] that only repeats what kind of device it is ("iPhone",
 * "iPad": all an iOS app is told without a special entitlement) gives way to the model, and is used only when neither
 * the model nor the browser says more. A [userAgent] this does not recognise is shown as it is, last of all.
 *
 * [systemName] may itself be a browser's user agent: the web client sent one, cut to 128 characters, and rows kept
 * from then still hold it.
 */
internal fun deviceDisplayName(
    givenName: String? = null,
    systemName: String?,
    model: String? = null,
    userAgent: String? = null,
    platform: String? = null,
): String? {
    val reported = systemName?.takeIf { it.isNotBlank() }
    val browser = [reported, userAgent].firstNotNullOfOrNull { it?.let(::browserInWords) }
    return sequenceOf(
        givenName,
        reported?.takeUnless { it in GENERIC_NAMES || it.isUserAgent() },
        model?.let { appleModelName(it) ?: it },
        browser,
        reported?.takeIf { it in GENERIC_NAMES },
        platform,
        userAgent,
    ).firstOrNull { !it.isNullOrBlank() }
}

/** The name of the device this describes: [deviceDisplayName]. */
internal fun DeviceInfo.displayName(): String? =
    deviceDisplayName(systemName = deviceName, model = deviceModel, platform = platform)

/**
 * The name of the device a listen was recorded on, or null when it was this one ([thisDevice]) or was never recorded.
 *
 * [label] is what was stored with the listen. An "iPhone" stored before models were known, read on an iPhone, may well
 * be this phone, so it is not called another device.
 */
internal fun otherDeviceName(
    label: String?,
    thisDevice: DeviceInfo,
): String? {
    val name = deviceDisplayName(systemName = label) ?: return null
    return name.takeUnless { it == thisDevice.displayName() || (it in GENERIC_NAMES && it == thisDevice.deviceName) }
}

/** What iOS, iPadOS and tvOS call every device when an app may not know its own name. */
private val GENERIC_NAMES = setOf(GENERIC_IPHONE, GENERIC_IPAD, GENERIC_APPLE_TV)

private fun String.isUserAgent() = startsWith("Mozilla/")

/**
 * "Firefox on Linux" from a browser's user agent, or null when [userAgent] is not one. Reads agents cut short too:
 * Safari's own token is the last word, so a cut agent is known by its `Version/`.
 */
internal fun browserInWords(userAgent: String): String? {
    if (!userAgent.isUserAgent()) return null
    val browser = BROWSER_TOKENS.firstOrNull { [token, _] -> token in userAgent }?.second
    val system = SYSTEM_TOKENS.firstOrNull { [token, _] -> token in userAgent }?.second
    return listOfNotNull(browser ?: "Browser".takeIf { system != null }, system)
        .takeIf { it.isNotEmpty() }
        ?.joinToString(" on ")
}

/** Most telling first: every Chromium browser also says Chrome, and nearly every browser says Safari. */
private val BROWSER_TOKENS =
    [
        "Edg/" to "Edge",
        "EdgA/" to "Edge",
        "EdgiOS/" to "Edge",
        "OPR/" to "Opera",
        "SamsungBrowser/" to "Samsung Internet",
        "Firefox/" to "Firefox",
        "FxiOS/" to "Firefox",
        "CriOS/" to "Chrome",
        "Chrome/" to "Chrome",
        "Version/" to "Safari",
        "Safari/" to "Safari",
    ]

/** Most telling first: Android agents also say Linux, and an iPhone's also says "like Mac OS X". */
private val SYSTEM_TOKENS =
    [
        "iPhone" to GENERIC_IPHONE,
        "iPad" to GENERIC_IPAD,
        "Android" to "Android",
        "CrOS" to "ChromeOS",
        "Windows" to "Windows",
        "Macintosh" to "Mac",
        "Linux" to "Linux",
    ]
