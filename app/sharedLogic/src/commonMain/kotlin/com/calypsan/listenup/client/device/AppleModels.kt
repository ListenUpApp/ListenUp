package com.calypsan.listenup.client.device

internal const val GENERIC_IPHONE = "iPhone"
internal const val GENERIC_IPAD = "iPad"
internal const val GENERIC_APPLE_TV = "Apple TV"

private val HARDWARE_IDENTIFIER = Regex("""(iPhone|iPad|AppleTV)\d+,\d+""")

/**
 * What Apple calls the iPhone or iPad with this hardware [identifier] (`iPhone18,1` is an "iPhone 17 Pro"), or null
 * when [identifier] is not one. One this table does not know yet is just an "iPhone" or an "iPad". Every
 * Apple TV is just an "Apple TV": the room it stands in says more than its generation.
 */
internal fun appleModelName(identifier: String): String? {
    val family = HARDWARE_IDENTIFIER.matchEntire(identifier)?.run { groupValues[1] } ?: return null
    return APPLE_MODEL_NAMES[identifier] ?: if (family == "AppleTV") GENERIC_APPLE_TV else family
}

/**
 * Every iPhone and iPad that runs iOS or iPadOS 26 or later. The identifiers are from https://api.ipsw.me/v4/devices;
 * the names are the ones on Apple's https://support.apple.com/en-us/108044 (iPhone) and
 * https://support.apple.com/en-us/108043 (iPad), except that the first iPad Pro 11-inch says so.
 */
private val APPLE_MODEL_NAMES: Map<String, String> =
    buildMap {
        model("iPhone 11", "iPhone12,1")
        model("iPhone 11 Pro", "iPhone12,3")
        model("iPhone 11 Pro Max", "iPhone12,5")
        model("iPhone SE (2nd generation)", "iPhone12,8")
        model("iPhone 12 mini", "iPhone13,1")
        model("iPhone 12", "iPhone13,2")
        model("iPhone 12 Pro", "iPhone13,3")
        model("iPhone 12 Pro Max", "iPhone13,4")
        model("iPhone 13 Pro", "iPhone14,2")
        model("iPhone 13 Pro Max", "iPhone14,3")
        model("iPhone 13 mini", "iPhone14,4")
        model("iPhone 13", "iPhone14,5")
        model("iPhone SE (3rd generation)", "iPhone14,6")
        model("iPhone 14", "iPhone14,7")
        model("iPhone 14 Plus", "iPhone14,8")
        model("iPhone 14 Pro", "iPhone15,2")
        model("iPhone 14 Pro Max", "iPhone15,3")
        model("iPhone 15", "iPhone15,4")
        model("iPhone 15 Plus", "iPhone15,5")
        model("iPhone 15 Pro", "iPhone16,1")
        model("iPhone 15 Pro Max", "iPhone16,2")
        model("iPhone 16 Pro", "iPhone17,1")
        model("iPhone 16 Pro Max", "iPhone17,2")
        model("iPhone 16", "iPhone17,3")
        model("iPhone 16 Plus", "iPhone17,4")
        model("iPhone 16e", "iPhone17,5")
        model("iPhone 17 Pro", "iPhone18,1")
        model("iPhone 17 Pro Max", "iPhone18,2")
        model("iPhone 17", "iPhone18,3")
        model("iPhone Air", "iPhone18,4")
        model("iPhone 17e", "iPhone18,5")
        model("iPhone 18 Pro", "iPhone19,2")
        model("iPhone 18 Pro Max", "iPhone19,3", "iPhone19,7")
        model("iPhone Duo", "iPhone19,4")
        model("iPad Pro 11-inch (1st generation)", "iPad8,1", "iPad8,2", "iPad8,3", "iPad8,4")
        model("iPad Pro 12.9-inch (3rd generation)", "iPad8,5", "iPad8,6", "iPad8,7", "iPad8,8")
        model("iPad Pro 11-inch (2nd generation)", "iPad8,9", "iPad8,10")
        model("iPad Pro 12.9-inch (4th generation)", "iPad8,11", "iPad8,12")
        model("iPad mini (5th generation)", "iPad11,1", "iPad11,2")
        model("iPad Air (3rd generation)", "iPad11,3", "iPad11,4")
        model("iPad (8th generation)", "iPad11,6", "iPad11,7")
        model("iPad (9th generation)", "iPad12,1", "iPad12,2")
        model("iPad Air (4th generation)", "iPad13,1", "iPad13,2")
        model("iPad Pro 11-inch (3rd generation)", "iPad13,4", "iPad13,5", "iPad13,6", "iPad13,7")
        model("iPad Pro 12.9-inch (5th generation)", "iPad13,8", "iPad13,9", "iPad13,10", "iPad13,11")
        model("iPad Air (5th generation)", "iPad13,16", "iPad13,17")
        model("iPad (10th generation)", "iPad13,18", "iPad13,19")
        model("iPad mini (6th generation)", "iPad14,1", "iPad14,2")
        model("iPad Pro 11-inch (4th generation)", "iPad14,3", "iPad14,4")
        model("iPad Pro 12.9-inch (6th generation)", "iPad14,5", "iPad14,6")
        model("iPad Air 11-inch (M2)", "iPad14,8", "iPad14,9")
        model("iPad Air 13-inch (M2)", "iPad14,10", "iPad14,11")
        model("iPad Air 11-inch (M3)", "iPad15,3", "iPad15,4")
        model("iPad Air 13-inch (M3)", "iPad15,5", "iPad15,6")
        model("iPad (A16)", "iPad15,7", "iPad15,8")
        model("iPad mini (A17 Pro)", "iPad16,1", "iPad16,2")
        model("iPad Pro 11-inch (M4)", "iPad16,3", "iPad16,4")
        model("iPad Pro 13-inch (M4)", "iPad16,5", "iPad16,6")
        model("iPad Air 11-inch (M4)", "iPad16,8", "iPad16,9")
        model("iPad Air 13-inch (M4)", "iPad16,10", "iPad16,11")
        model("iPad Pro 11-inch (M5)", "iPad17,1", "iPad17,2")
        model("iPad Pro 13-inch (M5)", "iPad17,3", "iPad17,4")
        model("iPad mini (A20 Pro)", "iPad19,1", "iPad19,2")
    }

private fun MutableMap<String, String>.model(
    name: String,
    vararg identifiers: String,
) {
    identifiers.forEach { put(it, name) }
}
