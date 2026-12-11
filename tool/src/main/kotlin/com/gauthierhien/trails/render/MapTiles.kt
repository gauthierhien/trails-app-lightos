package com.gauthierhien.trails.render

import com.gauthierhien.trails.MapDownloads
import com.gauthierhien.trails.dem.DemSource
import java.io.File

/** One tile cache and relief source for the whole app, shared by Overview and Follow. */
object MapTiles {
    @Volatile private var dem: DemSource? = null
    @Volatile private var cache: TileCache? = null

    fun dem(filesDir: File): DemSource = dem ?: synchronized(this) {
        dem ?: DemSource(MapDownloads.storage(filesDir)).also { dem = it }
    }

    /** Bytes of downloaded maps on the phone. */
    fun storedBytes(filesDir: File): Long =
        MapDownloads.storage(filesDir).root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Forgets drawn tiles and relief, after the maps were deleted. */
    fun reset() = synchronized(this) {
        cache?.close()
        cache = null
        dem = null
    }

    fun cache(filesDir: File): TileCache = cache ?: synchronized(this) {
        cache ?: TileCache(TileRenderer(MapDownloads.storage(filesDir), MapStyle(dark = true), dem(filesDir)))
            .also { cache = it }
    }
}
