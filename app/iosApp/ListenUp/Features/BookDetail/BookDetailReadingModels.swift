import Foundation
import Shared

/// Where the reader is with the book. Native projection of the shared `ReadingStage`.
enum BookReadingStage: Equatable {
    case notStarted, inProgress, finished

    init(_ stage: ReadingStage) {
        switch stage.sealedType() {
        case .notStarted: self = .notStarted
        case .inProgress: self = .inProgress
        case .finished: self = .finished
        }
    }
}

/// Book Detail's primary button. Native projection of the shared `PrimaryAction`.
enum BookPrimaryActionKind: Equatable {
    case play, resume, listenAgain, unavailableOffline

    init(_ action: PrimaryAction) {
        switch action.sealedType() {
        case .play: self = .play
        case .resume: self = .resume
        case .listenAgain: self = .listenAgain
        case .unavailableOffline: self = .unavailableOffline
        }
    }
}

/// A section below the action unit. Native projection of the shared `BookDetailSection`.
enum BookDetailSectionKind: Equatable, Hashable {
    case about, ratings, hardcover, readers, chapters, details

    init(_ section: BookDetailSection) {
        switch section.sealedType() {
        case .about: self = .about
        case .ratings: self = .ratings
        case .hardcover: self = .hardcover
        case .readers: self = .readers
        case .chapters: self = .chapters
        case .details: self = .details
        }
    }
}

/// The chapter the saved position is in.
struct BookCurrentChapter: Equatable {
    let index: Int
    /// The number it is shown with; nil for one shown as its part's heading.
    let number: Int?
    let title: String
    let startMs: Int64
    let elapsedInChapterMs: Int64
    /// The part it sits in, for "Part I · Ch. 7 · 5"; nil outside any part.
    let partTitle: String?
    /// The chapter's id, the one its row carries.
    let chapterId: String
    /// Your avatar, drawn on this chapter's row as anyone else's is on theirs; nil until you are known.
    let you: ChapterReaderFaceRow?

    init(
        index: Int,
        number: Int?,
        title: String,
        startMs: Int64,
        elapsedInChapterMs: Int64,
        partTitle: String? = nil,
        chapterId: String = "",
        you: ChapterReaderFaceRow? = nil
    ) {
        self.index = index
        self.number = number
        self.title = title
        self.startMs = startMs
        self.elapsedInChapterMs = elapsedInChapterMs
        self.partTitle = partTitle
        self.chapterId = chapterId
        self.you = you
    }

    init(_ chapter: CurrentChapter) {
        self.init(index: Int(chapter.index), number: chapter.number.map { Int($0) }, title: chapter.title,
                  startMs: chapter.startMs, elapsedInChapterMs: chapter.elapsedInChapterMs,
                  partTitle: chapter.partTitle, chapterId: chapter.chapterId,
                  you: chapter.you.map(ChapterReaderFaceRow.init))
    }

    /// Back to the shared value, so the shared `ChapterReadership.withYou` places you: the rule is decided once.
    var shared: CurrentChapter {
        CurrentChapter(index: Int32(index), number: number.map { Int32($0) }, title: title, startMs: startMs,
                       elapsedInChapterMs: elapsedInChapterMs, partTitle: partTitle, chapterId: chapterId,
                       you: you.map { ChapterReaderFace(userId: $0.id, displayName: $0.displayName,
                                                        isLive: $0.isLive, isYou: $0.isYou) })
    }
}

/// When a finished book was read.
struct BookFinishedSpan: Equatable {
    let startedAtMs: Int64?
    let finishedAtMs: Int64

    init(startedAtMs: Int64?, finishedAtMs: Int64) {
        self.startedAtMs = startedAtMs
        self.finishedAtMs = finishedAtMs
    }

    init(_ span: FinishedSpan) {
        self.init(startedAtMs: span.startedAtMs, finishedAtMs: span.finishedAtMs)
    }
}

/// Book Detail's reading state — stage, the sections to show in the visit's order, the About clamp, the primary action, the current chapter and its
/// window, time left, the finished span, the download size and the admin-only scan flag —
/// projected to native values once, at the observer, from the shared `Ready`.
struct BookReadingState: Equatable {
    var stage: BookReadingStage = .notStarted
    /// The sections the page shows, in the visit's stage order: the shared `shownSections`, held-book rule included.
    var shownSections: [BookDetailSectionKind] = []
    /// Description lines on a phone before "Read more" (the shared `aboutLineLimit`).
    var aboutLineLimit = 4
    var primaryAction: BookPrimaryActionKind = .play
    var currentChapter: BookCurrentChapter?
    var chapterPreview: [BookChapterRow] = []
    /// The chapters with their parts and books; nil for a flat book, which draws `chapterPreview`.
    var groupedChapters: BookGroupedChapters?
    var timeRemainingMs: Int64?
    /// The shared percent while in progress (`BookProgress`); nil otherwise.
    var progressPercent: Int?
    var finishedSpan: BookFinishedSpan?
    var downloadSizeBytes: Int64 = 0
    var showScanWarning = false

    init() {}

    init(_ ready: BookDetailUiStateReady) {
        stage = BookReadingStage(ready.readingStage)
        shownSections = ready.shownSections.map(BookDetailSectionKind.init)
        aboutLineLimit = Int(ready.aboutLineLimit)
        primaryAction = BookPrimaryActionKind(ready.primaryAction)
        currentChapter = ready.currentChapter.map(BookCurrentChapter.init)
        chapterPreview = ready.chapterPreview.map { BookChapterRow($0) }
        groupedChapters = ready.groupedChapters.map(BookGroupedChapters.init)
        timeRemainingMs = ready.timeRemainingMs
        progressPercent = ready.progressPercent.map { Int($0) }
        finishedSpan = ready.finishedSpan.map(BookFinishedSpan.init)
        downloadSizeBytes = ready.downloadSizeBytes
        showScanWarning = ready.showScanWarning
    }
}

/// Who else is reading, for the hero's social line. `nil` when nobody but you is.
struct ReadersSocialLine: Equatable {
    let listening: [String]
    let finished: [String]
    let avatarUserIds: [String]
    /// The avatars' names, in step with `avatarUserIds`: the initials while a picture loads.
    let avatarNames: [String]
    let othersCount: Int

    init(listening: [String], finished: [String], avatarUserIds: [String], avatarNames: [String]? = nil,
         othersCount: Int) {
        self.listening = listening
        self.finished = finished
        self.avatarUserIds = avatarUserIds
        self.avatarNames = avatarNames ?? Array((listening + finished).prefix(avatarUserIds.count))
        self.othersCount = othersCount
    }

    init?(_ summary: ReadersSummary) {
        guard !summary.avatars.isEmpty else { return nil }
        listening = summary.listening.map(\.firstName)
        finished = summary.finished.map(\.firstName)
        avatarUserIds = summary.avatars.map(\.userId)
        avatarNames = summary.avatars.map(\.displayName)
        othersCount = Int(summary.othersCount)
    }
}
