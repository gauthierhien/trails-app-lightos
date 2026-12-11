package com.gauthierhien.trails.dem

import kotlin.math.floor

/**
 * Elevation (metres) of one Terrarium tile, with a 1-pixel border taken from its neighbours so
 * contours and sampling don't break at tile edges. Grid cell (gx, gy) is tile pixel (gx-1, gy-1);
 * the grid is [STRIDE] x [STRIDE].
 */
class DemGrid(val values: FloatArray) {
    init { require(values.size == STRIDE * STRIDE) }

    operator fun get(gx: Int, gy: Int) = values[gy * STRIDE + gx]

    /** Bilinear elevation at a position inside the tile, as fractions 0..1 from its top left. */
    fun sample(fx: Double, fy: Double): Float {
        // Pixel centres sit at (p + 0.5) / SIZE; +1 for the border.
        val gx = (fx * SIZE - 0.5 + 1).coerceIn(0.0, STRIDE - 1.001)
        val gy = (fy * SIZE - 0.5 + 1).coerceIn(0.0, STRIDE - 1.001)
        val x0 = floor(gx).toInt(); val y0 = floor(gy).toInt()
        val tx = (gx - x0).toFloat(); val ty = (gy - y0).toFloat()
        val top = this[x0, y0] * (1 - tx) + this[x0 + 1, y0] * tx
        val bottom = this[x0, y0 + 1] * (1 - tx) + this[x0 + 1, y0 + 1] * tx
        return top * (1 - ty) + bottom * ty
    }

    companion object {
        const val SIZE = 256
        const val STRIDE = SIZE + 2
        /** Relief is only downloaded at z12: in Europe the source is a 30 m model at every zoom. */
        const val ZOOM = 12
    }
}

object Terrarium {
    /** Metres from a Terrarium pixel: (R * 256 + G + B / 256) - 32768. */
    fun elevation(argb: Int): Float {
        val r = (argb ushr 16) and 0xff
        val g = (argb ushr 8) and 0xff
        val b = argb and 0xff
        return (r * 256 + g + b / 256f) - 32768f
    }

    /**
     * Grid for the tile whose ARGB pixels ([DemGrid.SIZE]² each) are [center]; [neighbour] gives
     * the pixels of the tile at offset (dx, dy), or null when it isn't there, in which case the
     * tile's own edge is repeated.
     */
    fun grid(center: IntArray, neighbour: (dx: Int, dy: Int) -> IntArray?): DemGrid =
        DemGrid(values(center, neighbour, 1))

    /**
     * Elevations of the tile with a [border] of pixels from its neighbours on every side:
     * (SIZE + 2 * border)² values, cell (gx, gy) being tile pixel (gx - border, gy - border).
     */
    fun values(center: IntArray, neighbour: (dx: Int, dy: Int) -> IntArray?, border: Int): FloatArray {
        val n = DemGrid.SIZE
        val s = n + 2 * border
        val out = FloatArray(s * s)
        val cache = HashMap<Long, IntArray?>()
        fun tile(dx: Int, dy: Int): IntArray? =
            if (dx == 0 && dy == 0) center else cache.getOrPut(dx * 8L + dy) { neighbour(dx, dy) }
        for (gy in 0 until s) for (gx in 0 until s) {
            val px = gx - border; val py = gy - border
            val dx = if (px < 0) -1 else if (px >= n) 1 else 0
            val dy = if (py < 0) -1 else if (py >= n) 1 else 0
            val t = tile(dx, dy)
            out[gy * s + gx] = if (t != null) {
                elevation(t[(py - dy * n) * n + (px - dx * n)])
            } else {
                elevation(center[py.coerceIn(0, n - 1) * n + px.coerceIn(0, n - 1)])
            }
        }
        return out
    }
}
