package com.calypsan.listenup.core

import android.app.ActivityManager
import android.content.Context
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.request.crossfade
import coil3.util.DebugLogger
import okio.Path.Companion.toOkioPath

private const val DISK_CACHE_MAX_SIZE_BYTES = 50L * 1024 * 1024 // 50 MB
private const val BYTES_PER_MB = 1024L * 1024
private const val HEAP_SHARE_DIVISOR = 4

/**
 * Factory for creating configured Coil ImageLoader instances.
 *
 * Configures Coil for optimal loading of book cover images:
 * - Loads from local file storage (covers pre-downloaded during sync)
 * - Memory cache for fast repeated access (a quarter of the device's normal heap)
 * - Disk cache for decoded bitmaps (50 MB, separate from source images)
 * - Crossfade animation for smooth UX
 *
 * Note: Server URL fallback for missing covers is handled directly in
 * BookCoverImage via produceState, not through Coil interceptors.
 */
object ImageLoaderFactory {
    fun create(
        context: Context,
        debug: Boolean = false,
    ): ImageLoader =
        ImageLoader
            .Builder(context)
            .memoryCache {
                MemoryCache
                    .Builder()
                    .maxSizeBytes(memoryCacheBytes(context))
                    .build()
            }.diskCache {
                DiskCache
                    .Builder()
                    .directory(context.cacheDir.resolve("image_cache").toOkioPath())
                    .maxSizeBytes(DISK_CACHE_MAX_SIZE_BYTES)
                    .build()
            }.crossfade(enable = true)
            .apply {
                if (debug) {
                    logger(DebugLogger())
                }
            }.build()

    /**
     * A quarter of the heap a normal app gets. Coil's own percentage counts from the large heap once the manifest asks
     * for one, and that room is for the player's tables of long books, not for more covers.
     */
    private fun memoryCacheBytes(context: Context): Long =
        context.getSystemService(ActivityManager::class.java).memoryClass * BYTES_PER_MB / HEAP_SHARE_DIVISOR
}
