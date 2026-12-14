package com.gauthierhien.trails.render

import android.graphics.Bitmap
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Rendered display tiles, kept in memory (about 1 MB each). Tiles are drawn one at a time off the
 * main thread, newest request first, so panning shows what's on screen before what scrolled away.
 */
class TileCache(private val renderer: TileRenderer, val capacity: Int = 40) {
    val style get() = renderer.style
    private data class Key(val z: Int, val x: Int, val y: Int)

    /** A tile with no data: remembered so it isn't drawn again and again. */
    private val none = RenderedTile(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888), emptyList())
    private val tiles = LruCache<Key, RenderedTile>(capacity)
    private val queue = ArrayDeque<Key>()
    private val lock = Any()
    private var working = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _version = MutableStateFlow(0)
    /** Bumps whenever a tile is ready; the map redraws on it. */
    val version: StateFlow<Int> = _version

    /** The tile if it's ready, without queuing it: for stand-ins while the right tile is drawn. */
    fun peek(z: Int, x: Int, y: Int): Bitmap? = tiles.get(Key(z, x, y))?.takeIf { it !== none }?.bitmap

    /** True once the tile is known to have no data (outside the downloaded corridor). */
    fun isEmpty(z: Int, x: Int, y: Int): Boolean = tiles.get(Key(z, x, y)) === none

    /** Labels of the tile if it's ready. */
    fun labels(z: Int, x: Int, y: Int): List<MapLabel> = tiles.get(Key(z, x, y))?.labels.orEmpty()

    /** The tile if it's ready; otherwise null, and it's queued. */
    fun get(z: Int, x: Int, y: Int): Bitmap? {
        val key = Key(z, x, y)
        tiles.get(key)?.let { return it.takeIf { it !== none }?.bitmap }
        synchronized(lock) {
            queue.remove(key)
            queue.addLast(key)
            // Only what's on screen matters; drop requests long scrolled away.
            while (queue.size > 48) queue.removeFirst()
            if (!working) { working = true; scope.launch { work() } }
        }
        return null
    }

    private fun work() {
        while (true) {
            val key = synchronized(lock) { queue.removeLastOrNull() ?: run { working = false; return } }
            if (tiles.get(key) != null) continue
            val tile = runCatching { renderer.render(key.z, key.x, key.y) }.getOrNull()
            tiles.put(key, tile ?: none)
            _version.value++
        }
    }

    fun close() {
        scope.cancel()
        tiles.evictAll()
    }
}
