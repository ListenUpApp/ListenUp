package com.calypsan.listenup.web.design

import androidx.compose.runtime.Composable
import org.jetbrains.compose.web.attributes.AttrsScope
import org.w3c.dom.Element

/**
 * The icon set, as a closed type rather than the design kit's string keys.
 *
 * `webPatterns.jsx` looks icons up by name and silently renders an empty `<svg>` on a miss — a
 * typo becomes an invisible icon, not an error. An enum moves that to compile time, which is the
 * whole reason the body is Kotlin.
 *
 * Every icon the web client draws comes from here — including the ones a page used to type as a
 * glyph (`×`, `→`), which took the font's shape and weight rather than the set's stroke. The set
 * grows as screens ask for entries, rather than porting the design kit's whole table up front.
 *
 * Path data is copied verbatim from the design project's icon tables (`webPatterns.jsx`'s
 * `X_PATHS`, `webShell.jsx`'s `SHELL_PATHS`) — the design project owns the geometry, this is a
 * mirror.
 */
enum class WebIcon(
    internal val path: String,
    internal val solid: Boolean = false,
) {
    // From the Hardcover sync canvas (2026-09-30): a sync that is not keeping up.
    Alert("M12 3.5L2.5 20h19z M12 10v4.5 M12 17.5h.01"),
    ArrowDown("M12 4v15 M6 13l6 6 6-6"),
    ArrowRight("M4 12h15 M13 6l6 6-6 6"),
    ArrowUp("M12 20V5 M6 11l6-6 6 6"),
    Book("M5 4a1 1 0 0 1 1-1h13v16H6a2 2 0 0 0-2 2V5 M9 3v15"),
    Bell("M12 3a6 6 0 0 0-6 6c0 4-1.5 5.5-1.5 5.5h15S18 13 18 9a6 6 0 0 0-6-6 M10 18a2 2 0 0 0 4 0"),
    Bookmark("M6 3h12v18l-6-4-6 4z"),
    Share("M12 3v12M12 3l-4 4M12 3l4 4M5 13v6a1 1 0 001 1h12a1 1 0 001-1v-6"),
    Check("M4.5 12.5l5 5 10-10"),
    ChevronDown("M6 9l6 6 6-6"),
    ChevronUp("M6 15l6-6 6 6"),
    ChevronLeft("M15 5l-7 7 7 7"),
    ChevronRight("M9 5l7 7-7 7"),
    Clock("M12 12m-9 0a9 9 0 1 0 18 0a9 9 0 1 0-18 0 M12 7v5.5l3.5 2"),

    // From the image-framing canvas (2026-10-13): Adjust photo, the crop marks.
    Crop("M7 3v14h14 M3 7h14v14"),
    Cog(
        "M12 12m-3 0a3 3 0 1 0 6 0a3 3 0 1 0-6 0 M12 2.5v3 M12 18.5v3 M2.5 12h3 M18.5 12h3 " +
            "M5.1 5.1l2.1 2.1 M16.8 16.8l2.1 2.1 M18.9 5.1l-2.1 2.1 M7.2 16.8l-2.1 2.1",
    ),
    Compass(
        "M12 12m-9 0a9 9 0 1 0 18 0a9 9 0 1 0-18 0 M15.6 8.4l-2.2 5.2-5.2 2.2 2.2-5.2z",
    ),
    Download("M12 3v11 M8 10.5l4 4 4-4 M4 20h16"),

    // The Devices screen's device kinds. None is mirrored from the design project, which carries no
    // device glyphs; each is the standard outline for its kind. Reconcile if the project grows them.
    DeviceBrowser(
        "M12 12m-9 0a9 9 0 1 0 18 0a9 9 0 1 0-18 0 M3 12h18 " +
            "M12 3c2.5 2.5 3.5 5.5 3.5 9S14.5 18.5 12 21c-2.5-2.5-3.5-5.5-3.5-9S9.5 5.5 12 3z",
    ),
    DeviceCar(
        "M4 17v-5l2-5h12l2 5v5z M4 12h16 M7.5 14.5h.01 M16.5 14.5h.01 M6 17v2 M18 17v2",
    ),
    DeviceCast("M4 7V6h16v12h-6 M4 11a7 7 0 0 1 7 7 M4 15a3 3 0 0 1 3 3 M4 19h.01"),
    DeviceComputer("M5 5h14v10H5z M2.5 19h19"),
    DeviceHeadset("M3 8h18v8a1 1 0 0 1-1 1h-4l-2-3h-4l-2 3H4a1 1 0 0 1-1-1z"),
    DevicePhone("M8 3h8a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z M11 18h2"),
    DeviceSpeaker(
        "M7 3h10a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z M12 7.5h.01 " +
            "M12 15m-3 0a3 3 0 1 0 6 0a3 3 0 1 0-6 0",
    ),
    DeviceTablet("M6 3h12a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z M11 18h2"),
    DeviceTv("M3 5h18v12H3z M8 21h8 M12 17v4"),
    DeviceUnknown("M3 5h13v9H3z M2 18h15 M19 8h3v10h-3z"),
    DeviceWatch("M8 7h8v10H8z M9 7l.8-4h4.4l.8 4 M9 17l.8 4h4.4l.8-4"),

    // A link that leaves the app for another site, beside the words that say it opens a new tab.
    External("M14 4h6v6 M20 4l-9 9 M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5"),
    Eye(
        "M2.5 12s3.6-6.5 9.5-6.5S21.5 12 21.5 12s-3.6 6.5-9.5 6.5S2.5 12 2.5 12z " +
            "M12 12m-2.75 0a2.75 2.75 0 1 0 5.5 0a2.75 2.75 0 1 0-5.5 0",
    ),
    EyeOff(
        "M4 4l16 16 M9.9 5.7A9.6 9.6 0 0 1 12 5.5c5.9 0 9.5 6.5 9.5 6.5a17 17 0 0 1-3.4 4.1 " +
            "M6.5 7.6A17 17 0 0 0 2.5 12S6.1 18.5 12 18.5a9.4 9.4 0 0 0 3.4-.6 M9.8 9.9a3 3 0 0 0 4.2 4.2",
    ),

    /** A page with lines of text: a supplementary document. Android's `Description`, iOS's `doc.richtext`. */
    FileText(
        "M6 3h7l5 5v13H6z M13 3v5h5 M9 13h6 M9 16.5h6",
    ),

    /** Three lines, shortest last: Filter and sort. */
    FilterLines("M4 7h16 M7 12h10 M10 17h4"),
    Flame(
        "M12 3c3 3.5 4.5 5.8 4.5 8a4.5 4.5 0 0 1-9 0c0-1.2.4-2.3 1.2-3.4 " +
            "M12 20.5a4 4 0 0 1-2-7.5c.8 1.4 1.5 2 2 2s1.2-.6 2-2a4 4 0 0 1-2 7.5",
    ),

    // From the Hardcover sync canvas (2026-09-30): "How far you've listened".
    Headphones(
        "M4 15v-3a8 8 0 0 1 16 0v3 " +
            "M4.5 14h1A1.5 1.5 0 0 1 7 15.5v3A1.5 1.5 0 0 1 5.5 20h-1A1.5 1.5 0 0 1 3 18.5v-3A1.5 1.5 0 0 1 4.5 14z " +
            "M18.5 14h1a1.5 1.5 0 0 1 1.5 1.5v3a1.5 1.5 0 0 1-1.5 1.5h-1a1.5 1.5 0 0 1-1.5-1.5v-3a1.5 1.5 0 0 1 1.5-1.5z",
    ),
    Hash("M5 9h14 M5 15h14 M10 4l-2 16 M16 4l-2 16"),
    Grip("M5 9h14 M5 15h14"),

    /** Six dots: the handle a row is dragged by. Draw it with a heavy stroke, which is what makes a dot. */
    DragHandle("M9 6h.01 M15 6h.01 M9 12h.01 M15 12h.01 M9 18h.01 M15 18h.01"),
    Home("M4 11.4L12 4l8 7.4 M5.6 10v9.6h12.8V10 M9.6 19.6v-5.2h4.8v5.2"),

    // From the Admin Inbox canvas (2026-10-01): a tray — the inbox, and the Held marker's glyph.
    Info("M12 12m-9 0a9 9 0 1 0 18 0a9 9 0 1 0-18 0 M12 11v5 M12 7.5v.5"),
    Inbox("M3 13l2.6-8h12.8L21 13 M3 13v6h18v-6h-5l-1.5 2.5h-5L8 13z"),

    // Not mirrored from the design project — it carries no stack glyph. Three offset rectangles is
    // the standard "a set of things" shape; reconcile if the design project grows one.
    Layers("M12 3l8 4.5-8 4.5-8-4.5z M4 12l8 4.5 8-4.5 M4 16.5l8 4.5 8-4.5"),

    // The bar's Keyboard shortcuts (spec §5.1, `Shortcuts-WebDesktop`). Not mirrored from the design project, which
    // draws the button as a "?" key; a keyboard outline is the standard shape for it.
    Keyboard("M3 6.5h18v11H3z M6.5 10h.01 M10 10h.01 M13.5 10h.01 M17 10h.01 M7.5 14h9"),

    // From the keep-off canvas (#1541): a book kept off Hardcover.
    LinkOff(
        "M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1 M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1 M4 4l16 16",
    ),

    // Not mirrored from the design project, which has no list glyph. A numbered list is what
    // Android's Edit chapters carries (FormatListNumbered) and iOS's is a list too, so the held
    // panel's Edit chapters no longer wears Edit's pencil.
    ListOrdered("M10 6h10 M10 12h10 M10 18h10 M4 5l1.5-1v5 M3.5 15.5a1.5 1.5 0 0 1 3 .5L3.5 19h3"),
    Lock("M6 10.5h12v9.5H6z M8.75 10.5V7.5a3.25 3.25 0 0 1 6.5 0v3"),

    // Not mirrored from the design project — it carries a lock but no open one. This is
    // [Lock] with the shackle swung clear on the right, which is the standard pairing;
    // reconcile if the design project grows one.
    // From the image-framing canvas (2026-10-13): the editor's Reset, back to the centre crop.
    Undo("M4 12a8 8 0 1 0 3-6.2 M4 4v5h5"),
    Unlock("M6 10.5h12v9.5H6z M8.75 10.5V7.5a3.25 3.25 0 0 1 6.5 0"),
    LogIn("M14 3h5v18h-5 M4 12h11 M11 8l4 4-4 4"),
    LogOut("M10 3H5v18h5 M9 12h11 M16 8l4 4-4 4"),
    Mail("M3 6h18v12H3z M3 6.5l9 6.5 9-6.5"),
    Merge("M6 4v6a4 4 0 0 0 4 4h8 M14 10l4 4-4 4"),

    /** A microphone: the phone Now Playing's "Narrated by" line. */
    Mic("M12 3a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3z M5.5 11a6.5 6.5 0 0 0 13 0 M12 17.5V21"),
    Minus("M5 12h14"),

    // The board's sleep-timer glyph (Mini-WebDesktop): a crescent, what every platform's sleep control wears.
    Moon("M19 14.5A7.5 7.5 0 1 1 9.5 5a6 6 0 0 0 9.5 9.5z"),

    // Not mirrored — the design project's shell has no overflow entry, because the sidebar never
    // runs out of room. Three filled dots: the phone tab bar's "More".
    More(
        "M5 12m-1.7 0a1.7 1.7 0 1 0 3.4 0a1.7 1.7 0 1 0-3.4 0 " +
            "M12 12m-1.7 0a1.7 1.7 0 1 0 3.4 0a1.7 1.7 0 1 0-3.4 0 " +
            "M19 12m-1.7 0a1.7 1.7 0 1 0 3.4 0a1.7 1.7 0 1 0-3.4 0",
        solid = true,
    ),
    PanelLeft("M4 5h16v14H4z M9.5 5v14"),
    Pause("M8 5h3.2v14H8z M12.8 5H16v14h-3.2z", solid = true),
    Pencil("M4 20h4L20 8l-4-4L4 16z M14.5 5.5l4 4"),
    Person(
        "M10 8.5m-3.5 0a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0-7 0 M3 20c0-3.4 3.1-5.5 7-5.5s7 2.1 7 5.5",
    ),
    Plus("M12 5v14 M5 12h14"),
    Play("M8 5l11 7-11 7z", solid = true),

    // From the Hardcover sync canvas (2026-09-30): Sync now and Try again — two arcs chasing each other.
    Refresh("M20 11a8 8 0 0 0-14.9-3.9 M4 4v4h4 M4 13a8 8 0 0 0 14.9 3.9 M20 20v-4h-4"),
    Search("M11 11m-7 0a7 7 0 1 0 14 0a7 7 0 1 0-14 0 M20 20l-3.6-3.6"),

    // Not mirrored from the design project — it carries no sparkle. A four-point star with a small
    // companion is the standard "matched from somewhere else" glyph; reconcile if one appears.
    Sparkles(
        "M11 4l1.8 4.2L17 10l-4.2 1.8L11 16l-1.8-4.2L5 10l4.2-1.8z M17.5 15l.9 2.1 2.1.9-2.1.9-.9 2.1-.9-2.1-2.1-.9 2.1-.9z",
    ),

    // Not mirrored — the design project carries no skip glyphs, so these are the standard
    // counter-clockwise/clockwise rotation arrows the whole category uses. Reconcile them if the
    // design project grows a pair.
    SkipBack("M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8 M3 3v5h5"),
    SkipForward("M21 12a9 9 0 1 1-9-9c2.52 0 4.93 1 6.74 2.74L21 8 M21 3v5h-5"),

    // Previous and next chapter: the bar-and-triangle track glyphs every player uses for a step, not a seek.
    ChapterPrevious("M19 20L9 12l10-8z M5 19V5"),
    ChapterNext("M5 4l10 8-10 8z M19 5v14"),
    Shield("M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6z M9 12l2 2 4-4"),
    Shuffle("M16 3h5v5 M4 20L21 3 M21 16v5h-5 M15 15l6 6 M4 4l5 5"),
    Scissors(
        "M6 6l12 12 M18 6L9.5 14.5 M5 17.5a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0 " +
            "M5 6.5a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0",
    ),

    // Not mirrored either — the design project carries no crosshair. Circle plus four
    // ticks is the standard "put it exactly here" glyph; reconcile if one appears.
    Target("M12 12m-7 0a7 7 0 1 0 14 0a7 7 0 1 0-14 0 M12 2v3 M12 19v3 M2 12h3 M19 12h3"),
    Trash("M4 6h16 M9 6V4h6v2 M6 6l1 14h10l1-14 M10 10v7 M14 10v7"),
    Upload("M12 14V3 M8 6.5l4-4 4 4 M4 20h16"),
    UserPlus(
        "M10 8.5m-3.5 0a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0-7 0 M3 20c0-3.4 3.1-5.5 7-5.5s7 2.1 7 5.5 " +
            "M18.5 8v6 M15.5 11h6",
    ),

    // Not mirrored either — the design project has no star. The standard five-point outline, for
    // a reader line that is a rating and nothing else; reconcile if the design project grows one.
    Star("M12 3.5l2.6 5.3 5.9.85-4.25 4.15 1 5.85L12 16.9l-5.25 2.75 1-5.85L3.5 9.65l5.9-.85z"),

    // Not mirrored from the design project either — it carries no speaker glyph. The cone plus
    // two arcs is the standard shape for the category; reconcile if the design project grows one.
    Volume("M4 9.5h3.5L12 5.5v13l-4.5-4H4z M16 9.5a4 4 0 0 1 0 5 M18.5 7a7.5 7.5 0 0 1 0 10"),
    WifiOff("M2 8.5a15 15 0 0 1 4-2.5 M9.5 5.2A15 15 0 0 1 22 8.5 M8.5 15.5a5 5 0 0 1 7 0 M3 3l18 18"),
    X("M6 6l12 12 M18 6L6 18"),
    ;

    /** The path attribute is one string of space-separated subpaths, split on each `M` command. */
    internal fun subpaths(): List<String> =
        path.split(" M").mapIndexed { index, segment ->
            if (index == 0) segment else "M$segment"
        }
}

/**
 * Renders [icon] as an inline SVG.
 *
 * `stroke="currentColor"` is what lets a single icon inherit the coral of a selected row, the
 * muted ink of a resting one, and the paper of the bulk bar without any per-context variant.
 */
@Composable
fun Icon(
    icon: WebIcon,
    size: Int = DEFAULT_ICON_SIZE,
    strokeWidth: Double = DEFAULT_STROKE_WIDTH,
    attrs: (AttrsScope<Element>.() -> Unit)? = null,
) {
    Svg({
        attr("width", size.toString())
        attr("height", size.toString())
        attr("viewBox", "0 0 24 24")
        attr("fill", "none")
        attr("stroke-linecap", "round")
        attr("stroke-linejoin", "round")
        attr("aria-hidden", "true")
        attr("focusable", "false")
        attrs?.invoke(this)
    }) {
        icon.subpaths().forEach { subpath ->
            Path {
                attr("d", subpath)
                if (icon.solid) {
                    attr("fill", "currentColor")
                    attr("stroke", "none")
                } else {
                    attr("fill", "none")
                    attr("stroke", "currentColor")
                    attr("stroke-width", strokeWidth.toString())
                }
            }
        }
    }
}

private const val DEFAULT_ICON_SIZE = 18

private const val DEFAULT_STROKE_WIDTH = 1.8
