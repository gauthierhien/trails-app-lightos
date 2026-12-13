package com.gauthierhien.trails.dem

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.gauthierhien.trails.corridor.TileKey
import com.gauthierhien.trails.corridor.TileStorage
import com.gauthierhien.trails.render.Mercator

/** Downloaded relief tiles (z12 Terrarium PNGs), decoded on demand and kept in memory. */
class DemSource(private val storage: TileStorage) {
    private val pixels = LruCache<TileKey, IntArray>(12)
    private val grids = LruCache<TileKey, DemGrid>(6)
    private val contours = LruCache<Pair<TileKey, Int>, List<Contour>>(8)

    private fun key(x: Int, y: Int) = TileKey(TileKey.Kind.Terrain, DemGrid.ZOOM, x, y)

    @Synchronized
    private fun pixelsOf(x: Int, y: Int): IntArray? {
        val key = key(x, y)
        pixels.get(key)?.let { return it }
        val bytes = storage.read(key) ?: return null
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPremultiplied = false
        }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (bmp == null || bmp.width != DemGrid.SIZE || bmp.height != DemGrid.SIZE) {
            bmp?.recycle()
            // Damaged on disk (an empty file is the server's "no data" and stays): forget it.
            if (bytes.isNotEmpty()) storage.delete(key)
            return null
        }
        val out = IntArray(DemGrid.SIZE * DemGrid.SIZE)
        bmp.getPixels(out, 0, DemGrid.SIZE, 0, 0, DemGrid.SIZE, DemGrid.SIZE)
        bmp.recycle()
        pixels.put(key, out)
        return out
    }

    /** Grid of relief tile (x, y) at z12, or null when it isn't downloaded. */
    @Synchronized
    fun grid(x: Int, y: Int): DemGrid? {
        val key = key(x, y)
        grids.get(key)?.let { return it }
        val center = pixelsOf(x, y) ?: return null
        return Terrarium.grid(center) { dx, dy -> pixelsOf(x + dx, y + dy) }.also { grids.put(key, it) }
    }

    /** Contour lines of relief tile (x, y) every [interval] metres. */
    @Synchronized
    fun contours(x: Int, y: Int, interval: Int): List<Contour>? {
        val k = key(x, y) to interval
        contours.get(k)?.let { return it }
        val center = pixelsOf(x, y) ?: return null
        val wide = Terrarium.values(center, { dx, dy -> pixelsOf(x + dx, y + dy) }, 2)
        return Contours.ofWide(wide, interval).also { contours.put(k, it) }
    }

    /** Elevation at a point, or null when its relief tile isn't downloaded. */
    fun elevation(lat: Double, lon: Double): Float? {
        val n = 1 shl DemGrid.ZOOM
        val wx = Mercator.x(lon) * n
        val wy = Mercator.y(lat) * n
        val tx = wx.toInt(); val ty = wy.toInt()
        return grid(tx, ty)?.sample(wx - tx, wy - ty)
    }
}
