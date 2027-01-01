package com.calypsan.listenup.client.di

import com.calypsan.listenup.client.domain.repository.FeatureAvailabilities
import com.calypsan.listenup.client.playback.PlayerEngine
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.client.domain.repository.ActiveSessionRepository
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookAvailability
import com.calypsan.listenup.client.domain.repository.BookEditRepository
import com.calypsan.listenup.client.domain.repository.BookRatingRepository
import com.calypsan.listenup.client.domain.repository.BookReadersRepository
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.BookVisibilityRepository
import com.calypsan.listenup.client.domain.repository.CollectionRepository
import com.calypsan.listenup.client.domain.repository.ContributorRepository
import com.calypsan.listenup.client.domain.repository.DocumentRepository
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.LoadedBookRepository
import com.calypsan.listenup.client.playback.LoadedBookPlayhead
import com.calypsan.listenup.client.playback.BookStartOver
import com.calypsan.listenup.client.playback.LoadedBookRetry
import com.calypsan.listenup.client.domain.repository.GenreRepository
import com.calypsan.listenup.client.domain.repository.HardcoverRepository
import com.calypsan.listenup.client.domain.repository.ImageStagingRepository
import com.calypsan.listenup.client.domain.repository.LibraryRepository
import com.calypsan.listenup.client.domain.repository.MatchingRepository
import com.calypsan.listenup.client.domain.repository.MoodRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.ServerReachability
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.client.domain.repository.TagRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.domain.repository.UserProfileRepository
import com.calypsan.listenup.client.domain.usecase.book.LoadBookForEditUseCase
import com.calypsan.listenup.client.domain.usecase.book.UpdateBookUseCase
import com.calypsan.listenup.client.domain.usecase.readingorder.ObserveBookOrdersUseCase
import com.calypsan.listenup.client.domain.usecase.shelf.AddBooksToShelfUseCase
import com.calypsan.listenup.client.domain.usecase.shelf.CreateShelfUseCase
import com.calypsan.listenup.client.domain.usecase.shelf.RemoveBookFromShelfUseCase
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import kotlinx.coroutines.flow.Flow
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.test.verify.verify

/**
 * Leaf verify for [bookPresentationModule]. Per the architecture rubric every leaf Koin module
 * is covered by a `module.verify()` test in commonTest. The whitelist enumerates dependencies
 * that [bookPresentationModule] pulls in but other modules own:
 *
 *  - [BookRepository] — owned by `bookModule`.
 *  - [TagRepository] — owned by `genreTagModule`.
 *  - [PlaybackPositionRepository] — owned by `listeningModule`.
 *  - [UserRepository] — owned by `socialModule`.
 *  - [ShelfRepository] — owned by `shelfModule`.
 *  - [CollectionRepository] — owned by `collectionModule`.
 *  - [AddBooksToShelfUseCase] — owned by `shelfModule`.
 *  - [RemoveBookFromShelfUseCase] — owned by `shelfModule`.
 *  - [CreateShelfUseCase] — owned by `shelfModule`.
 *  - [ErrorBus] — owned by `appCoreModule`.
 *  - [BookAvailability] — owned by `clientSyncModule`.
 *  - [ServerReachability] — owned by `clientSyncModule`.
 *  - [DocumentRepository] — owned by `mediaModule`.
 *  - [InboxRepository] — owned by `collectionModule`.
 *  - [BookVisibilityRepository] — owned by `collectionModule`.
 *  - [BookReadersRepository] — owned by `socialModule`.
 *  - [BookRatingRepository] — owned by `shelfModule`.
 *  - [HardcoverRepository] — owned by `hardcoverClientModule` (the Book Detail Hardcover row).
 *  - [Flow] — Koin's verify resolves `BookRatingsViewModel`'s required `currentUserId:
 *    Flow<String?>` constructor param against the erased raw type (no default value to fall
 *    back on). The factory itself passes `get<AuthSession>().authState.signedInUserId()` at
 *    construction, not a Koin-resolved `Flow` — same shape as `ClientSyncModuleVerifyTest`'s
 *    `StateFlow` entry for `ConnectionHealthStore`.
 *  - [LoadBookForEditUseCase] — owned by `bookModule`.
 *  - [UpdateBookUseCase] — owned by `bookModule`.
 *  - [ContributorRepository] — owned by `contributorModule`.
 *  - [SeriesRepository] — owned by `seriesModule`.
 *  - [BookEditRepository] — owned by `bookModule`.
 *  - [ImageStagingRepository] — owned by `mediaModule`.
 *  - [MatchingRepository] — owned by `bookModule` (Match details and its receipt's Undo).
 *  - [LibraryRepository] — owned by `libraryModule` (matching starts in the library's Audible store).
 *  - [GenreRepository] — owned by `genreTagModule`.
 *  - [MoodRepository] — owned by `genreTagModule`.
 *  - [PlayerEngine] / [PlayerSession] — owned by the platform playback module and `playerModule`; the
 *    chapter editor's file boundaries read the first, its "Play from here" commands the second.
 *  - [PermissionsRepository] — owned by `socialModule`.
 *  - [UserProfileRepository] — owned by `socialModule` (who matched the book, on Book Detail's last-match row).
 *  - [ActiveSessionRepository] — owned by `socialModule` (who is listening now, for Book Detail's readers).
 *  - [AuthSession] — owned by `authModule` (the signed-in user the presence roster is fetched for).
 */
@OptIn(KoinExperimentalAPI::class)
class BookPresentationModuleVerifyTest :
    FunSpec({

        test("bookPresentationModule wires up against its declared external dependencies") {
            bookPresentationModule.verify(
                extraTypes =
                    [
                        PermissionsRepository::class,
                        BookRepository::class,
                        PlayerEngine::class,
                        PlayerSession::class,
                        TagRepository::class,
                        PlaybackPositionRepository::class,
                        UserRepository::class,
                        ShelfRepository::class,
                        CollectionRepository::class,
                        AddBooksToShelfUseCase::class,
                        RemoveBookFromShelfUseCase::class,
                        CreateShelfUseCase::class,
                        ErrorBus::class,
                        BookAvailability::class,
                        FeatureAvailabilities::class,
                        ServerReachability::class,
                        DocumentRepository::class,
                        InboxRepository::class,
                        BookVisibilityRepository::class,
                        BookReadersRepository::class,
                        BookRatingRepository::class,
                        HardcoverRepository::class,
                        Flow::class,
                        LoadBookForEditUseCase::class,
                        UpdateBookUseCase::class,
                        ContributorRepository::class,
                        SeriesRepository::class,
                        BookEditRepository::class,
                        ImageStagingRepository::class,
                        MatchingRepository::class,
                        LibraryRepository::class,
                        GenreRepository::class,
                        MoodRepository::class,
                        UserProfileRepository::class,
                        // The player's loaded book: Book Detail's current chapter says Now playing only for it.
                        LoadedBookRepository::class,
                        // The player's live playhead: Book Detail keeps up with the player for the loaded book.
                        LoadedBookPlayhead::class,
                        // The player's Retry: Book Detail's Retry on the player's stopped book is the player's own.
                        LoadedBookRetry::class,
                        BookStartOver::class,
                        // The orders that hold a book: a lambda built in the same definition from the use case.
                        ObserveBookOrdersUseCase::class,
                        Function1::class,
                        // Who is listening now, and for whom: Book Detail's readers ring a live listener.
                        ActiveSessionRepository::class,
                        AuthSession::class,
                    ],
            )
        }
    })
