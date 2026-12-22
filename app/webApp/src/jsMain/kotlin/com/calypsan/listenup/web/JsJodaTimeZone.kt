package com.calypsan.listenup.web

/**
 * kotlinx-datetime on JS resolves named zones through js-joda, which ships without tz data. Importing
 * `@js-joda/timezone` registers the IANA database, so `TimeZoneContext.System.get("Asia/Tokyo")` and
 * `TimeZoneContext.System.availableZoneIds()` work — the stats time zone picker and a manual stats zone need both.
 * The plugin reads the browser's zone once, at load, so Automatic follows a zone change only after a reload.
 */
@JsModule("@js-joda/timezone")
@JsNonModule
private external object JsJodaTimeZoneModule

/** Holds the module, so neither the compiler nor the bundler drops its import as unused. */
private var timeZoneDatabase: Any? = null

/** Imports the IANA database; call once at boot, before anything resolves a named zone. */
internal fun loadTimeZoneDatabase() {
    timeZoneDatabase = JsJodaTimeZoneModule
}
