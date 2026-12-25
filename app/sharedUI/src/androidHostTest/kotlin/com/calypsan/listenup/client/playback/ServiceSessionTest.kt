package com.calypsan.listenup.client.playback

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.service.media.MediaBrowserService
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.client.automotive.BrowseTree
import com.calypsan.listenup.client.automotive.browseRoot
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

private const val GO_TO_THE_PHONE = "Open ListenUp on your phone to choose a profile."

/** What a car that stays connected shows as people come and go on the phone, seen from a real `MediaBrowserCompat`. */
@RunWith(RobolectricTestRunner::class)
class ServiceSessionTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val service = Robolectric.buildService(BrowsedService::class.java).create().get()
    private val sessions =
        ServiceSession(
            build = { player, callback ->
                MediaLibrarySession
                    .Builder(service, player, callback)
                    .setLibraryErrorReplicationMode(MediaLibrarySession.LIBRARY_ERROR_REPLICATION_MODE_FATAL)
                    .build()
            },
            letGo = {},
            nobody = NobodysLibrary(scope) { GO_TO_THE_PHONE },
        )

    @After
    fun release() {
        sessions.release()
        scope.cancel()
    }

    @Test
    fun `a car that arrives while nobody's library is open is sent to the phone, then shows the library`() {
        val car = connectedCar()
        car.open(BrowseTree.ROOT)
        car.shown shouldBe mapOf(BrowseTree.ROOT to null)
        car.message(context) shouldBe GO_TO_THE_PHONE

        open("anna")

        car.shown shouldBe mapOf(BrowseTree.ROOT to ["anna's book"])
        car.message(context).shouldBeNull()
    }

    @Test
    fun `a car that stays through a change of profile never keeps the last person's books`() {
        open("anna")
        val car = connectedCar()
        car.open(BrowseTree.ROOT)
        car.shown shouldBe mapOf(BrowseTree.ROOT to ["anna's book"])

        sessions.close(isCarHere = true)
        idle()
        car.shown shouldBe mapOf(BrowseTree.ROOT to null)
        car.message(context) shouldBe GO_TO_THE_PHONE
        sessions.isCarHere shouldBe true

        open("ben")
        car.isConnected shouldBe true
        car.shown shouldBe mapOf(BrowseTree.ROOT to ["ben's book"])
    }

    @Test
    fun `without a car the session goes with its profile`() {
        val annas = open("anna")
        sessions.close(isCarHere = false)
        sessions.current.shouldBeNull()

        (open("ben") === annas) shouldBe false
    }

    @Test
    fun `a session a car was given stays for the next profile`() {
        val annas = open("anna")
        val _ = connectedCar()

        sessions.close(isCarHere = true)

        open("ben") shouldBeSameInstanceAs annas
    }

    private fun open(name: String): MediaLibrarySession =
        sessions.open(FakeExoPlayer(canAdvertiseSession = true), OneBook("$name's book")).also { idle() }

    private fun connectedCar(): Car {
        sessions.promise()
        service.session = checkNotNull(sessions.current)
        val component = ComponentName(context, BrowsedService::class.java)
        val binder = service.onBind(Intent(MediaBrowserService.SERVICE_INTERFACE))
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .setComponentNameAndServiceForBindService(component, binder)
        return Car(context, component).also { car ->
            car.connect()
            idle()
            car.isConnected shouldBe true
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
}

/** One person's library: a single book at the top. */
private class OneBook(
    private val id: String,
) : MediaLibrarySession.Callback {
    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(LibraryResult.ofItem(browseRoot(), params))

    override fun onSubscribe(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> = Futures.immediateFuture(LibraryResult.ofVoid(params))

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        val book =
            MediaItem
                .Builder()
                .setMediaId(id)
                .setMediaMetadata(
                    MediaMetadata
                        .Builder()
                        .setTitle(id)
                        .setIsPlayable(true)
                        .setIsBrowsable(false)
                        .build(),
                ).build()
        return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.of(book), params))
    }
}
