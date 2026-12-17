package com.calypsan.listenup.client.domain.stats

/**
 * Old names for places the picker lists, each mapped to the place's current IANA name.
 *
 * Taken from the IANA tz database's `backward` file (https://data.iana.org/time-zones/tzdb/backward), the
 * "Pre-1993 naming conventions", "Two-part names that were renamed mostly to three-part names in 1995" and
 * "Alternate names for the same location" sections, limited to `Area/City` names. Where that file notes a
 * same-place target (`#= TARGET1`), that is the name used here. The file's merged-zone sections are left out on
 * purpose: `Europe/Oslo` or `America/Montreal` name real cities a listener looks for, not spellings of another.
 */
internal val ianaBackwardLinks: Map<String, String> =
    mapOf(
        "Australia/ACT" to "Australia/Canberra",
        "Australia/LHI" to "Australia/Lord_Howe",
        "Australia/NSW" to "Australia/Sydney",
        "Australia/North" to "Australia/Darwin",
        "Australia/Queensland" to "Australia/Brisbane",
        "Australia/South" to "Australia/Adelaide",
        "Australia/Tasmania" to "Australia/Hobart",
        "Australia/Victoria" to "Australia/Melbourne",
        "Australia/West" to "Australia/Perth",
        "Australia/Yancowinna" to "Australia/Broken_Hill",
        "America/Buenos_Aires" to "America/Argentina/Buenos_Aires",
        "America/Catamarca" to "America/Argentina/Catamarca",
        "America/Cordoba" to "America/Argentina/Cordoba",
        "America/Indianapolis" to "America/Indiana/Indianapolis",
        "America/Jujuy" to "America/Argentina/Jujuy",
        "America/Knox_IN" to "America/Indiana/Knox",
        "America/Louisville" to "America/Kentucky/Louisville",
        "America/Mendoza" to "America/Argentina/Mendoza",
        "America/Virgin" to "America/St_Thomas",
        "Pacific/Samoa" to "Pacific/Pago_Pago",
        "Africa/Asmera" to "Africa/Asmara",
        "America/Godthab" to "America/Nuuk",
        "Asia/Ashkhabad" to "Asia/Ashgabat",
        "Asia/Calcutta" to "Asia/Kolkata",
        "Asia/Chungking" to "Asia/Chongqing",
        "Asia/Dacca" to "Asia/Dhaka",
        "Asia/Istanbul" to "Europe/Istanbul",
        "Asia/Katmandu" to "Asia/Kathmandu",
        "Asia/Macao" to "Asia/Macau",
        "Asia/Rangoon" to "Asia/Yangon",
        "Asia/Saigon" to "Asia/Ho_Chi_Minh",
        "Asia/Thimbu" to "Asia/Thimphu",
        "Asia/Ujung_Pandang" to "Asia/Makassar",
        "Asia/Ulan_Bator" to "Asia/Ulaanbaatar",
        "Atlantic/Faeroe" to "Atlantic/Faroe",
        "Europe/Kiev" to "Europe/Kyiv",
        "Europe/Nicosia" to "Asia/Nicosia",
        "Pacific/Ponape" to "Pacific/Pohnpei",
        "Pacific/Truk" to "Pacific/Chuuk",
    )
