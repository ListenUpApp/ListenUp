import Foundation
import ListenupContract
import Shared

/// Every sentence of the chapter chooser. Pure, so each is unit-tested.
enum PartChooserText {
    private static let separator = " · "

    /// The button that ends it: "Add", "Use" or "Save".
    static func finish(_ task: PartChooserTask) -> String {
        switch task {
        case .add: String(localized: "common.add")
        case .use: String(localized: "part_chooser.use_ios")
        case .change: String(localized: "common.save")
        }
    }

    // MARK: - The stories

    /// "Add 9" or "Use 2", or the word alone while none is chosen.
    static func finish(_ task: PartChooserTask, count: Int) -> String {
        switch (task, count) {
        case (_, 0), (.change, _): finish(task)
        case (.add, _): String(format: String(localized: "part_chooser.add_count_ios"), Int32(count))
        case (.use, _): String(format: String(localized: "part_chooser.use_count_ios"), Int32(count))
        }
    }

    /// "9 Stories in This Book"
    static func stories(_ count: Int) -> String {
        count == 1
            ? String(localized: "part_chooser.stories_one_ios")
            : String(format: String(localized: "part_chooser.stories_ios"), Int32(count))
    }

    /// "Ch 3–22 · 4h 12m"
    static func detail(_ story: StoryToChoose) -> String {
        [
            story.chapters.map { HistoryText.unbroken(String(localized: .partChaptersShort($0.label))) },
            HistoryText.unbroken(HistoryText.length(story.durationMs))
        ].compactMap(\.self).joined(separator: separator)
    }

    /// "The Ferryman, chapters 1 to 3, 2 hours 18 minutes", for VoiceOver.
    static func spoken(_ story: StoryToChoose) -> String {
        let length = SpokenHistory.length(story.durationMs)
        guard let chapters = story.chapters else { return "\(story.name), \(length)" }
        let place = chapters.first == chapters.last
            ? String(format: String(localized: "part.chapter_a11y"), story.name, Int32(chapters.first))
            : String(
                format: String(localized: "part.chapters_a11y"), story.name, Int32(chapters.first),
                Int32(chapters.last)
            )
        return "\(place), \(length)"
    }

    // MARK: - A chapter

    /// "Ch 77 · 19m", or "19m" for a chapter without a number.
    static func detail(_ chapter: ChapterToChoose) -> String {
        [
            chapter.number.map { String(localized: .partChaptersShort(String($0))) },
            HistoryText.length(chapter.durationMs)
        ].compactMap(\.self).joined(separator: separator)
    }

    /// "First", "Last", or both for a part of one chapter chosen twice.
    static func mark(_ end: PartChooserEnd) -> String {
        String(localized: end == .first ? "part_chooser.first_mark" : "part_chooser.last_mark")
    }

    /// "Chapter 16. Chapter 89 of 90, 46 minutes.", for VoiceOver.
    static func spoken(_ chapter: ChapterToChoose, total: Int) -> String {
        let length = SpokenHistory.length(chapter.durationMs)
        guard let number = chapter.number else { return "\(chapter.title), \(length)" }
        return String(
            format: String(localized: "part_chooser.chapter_a11y"), chapter.title, Int32(number), Int32(total), length
        )
    }

    /// What a tap on a chapter does while `end` is being chosen.
    static func hint(_ end: PartChooserEnd) -> String {
        String(localized: end == .first ? "part_chooser.make_first_a11y_ios" : "part_chooser.make_last_a11y_ios")
    }

    // MARK: - The two ends

    /// "First Chapter"
    static func title(of end: PartChooserEnd) -> String {
        String(localized: end == .first ? "part_chooser.first_chapter_ios" : "part_chooser.last_chapter_ios")
    }

    /// "73 · Low Water"; without a chapter yet, "Choose One" at the end being chosen and "Not Chosen" at the other.
    static func value(of end: PartChooserEnd, in page: PartChapters) -> String {
        guard let chapter = page.chapter(at: end) else {
            return String(localized: page.marker == end ? "part_chooser.choose_one_ios" : "part_chooser.not_chosen_ios")
        }
        return [chapter.number.map { String($0) }, chapter.title].compactMap(\.self).joined(separator: separator)
    }

    /// "17 chapters · 6h 17m", or which chapter to tap while the end being chosen has none.
    static func summary(_ page: PartChapters) -> String {
        guard let chosen = page.chosen else { return String(localized: "part_chooser.tap_first") }
        if chosen.last == nil { return String(localized: "part_chooser.tap_last") }
        return [count(chosen.count), HistoryText.length(chosen.durationMs)].joined(separator: separator)
    }

    /// "Chapter 62 is also in Lucky Tom. That's fine.", or "Some of these chapters are also in Lucky Tom, High Water
    /// and 3 more. That's fine."; nil without any.
    static func overlap(_ overlaps: [PartOverlap]) -> String? {
        guard let overlap = overlaps.first, let names = BookOrderText.names(of: overlaps.map(\.partName)) else {
            return nil
        }
        guard overlaps.count == 1, let chapters = overlap.chapters else {
            return String(localized: .partChooserOverlapSome(names))
        }
        if chapters.first == chapters.last {
            return String(
                format: String(localized: "part_chooser.overlap_one"), Int32(chapters.first), overlap.partName
            )
        }
        return String(
            format: String(localized: "part_chooser.overlap"), Int32(chapters.first), Int32(chapters.last),
            overlap.partName
        )
    }

    /// What VoiceOver hears after a chapter is chosen: "Low Water to Chapter 16. 17 chapters, 6 hours 17 minutes."
    static func chosen(_ chosen: ChosenChapters) -> String {
        let (chapters, length) = (count(chosen.count), SpokenHistory.length(chosen.durationMs))
        guard let last = chosen.last, last.id != chosen.first.id else {
            return String(localized: .partChooserChosenOneA11Y(chosen.first.title, chapters, length))
        }
        return String(localized: .partChooserChosenA11Y(chosen.first.title, last.title, chapters, length))
    }

    private static func count(_ chapters: Int) -> String {
        chapters == 1
            ? String(localized: "book.detail_chapter_count_one")
            : String(format: String(localized: "book.detail_chapter_count"), Int32(chapters))
    }

    /// "Use 200 characters or fewer."
    static var nameTooLong: String {
        String(format: String(localized: "part_chooser.name_too_long"), ReadingOrderPartName.shared.MAX_LENGTH)
    }

    // MARK: - After it

    /// "Added Low Water", "Added 2 parts", or "Added 3 to the order" with whole books among them.
    static func added(partNames: [String], bookCount: Int) -> String {
        if bookCount > 0 {
            return String(
                format: String(localized: "series.order_added_mixed"), Int32(partNames.count + bookCount)
            )
        }
        if partNames.count == 1, let name = partNames.first { return String(localized: .seriesOrderAddedPart(name)) }
        return String(format: String(localized: "series.order_added_parts"), Int32(partNames.count))
    }
}
