package com.gauthierhien.trails.render

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.tan

/**
 * Web Mercator in "world units": x and y from 0 to 1 over the whole map, y going down.
 * At display zoom z (fractional) the world is [TILE_PX] * 2^z pixels wide.
 */
object Mercator {
    const val TILE_PX = 512
    const val MIN_ZOOM = 3
    const val MAX_ZOOM = 17
    /** Below this display zoom there's no map data, only the track. */
    const val MIN_MAP_ZOOM = 8

    fun x(lon: Double) = (lon + 180.0) / 360.0

    fun y(lat: Double): Double {
        val r = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        return (1.0 - ln(tan(r) + 1.0 / kotlin.math.cos(r)) / PI) / 2.0
    }

    fun lon(x: Double) = x * 360.0 - 180.0
    fun lat(y: Double) = Math.toDegrees(atan(kotlin.math.sinh(PI * (1 - 2 * y))))

    fun worldPx(zoom: Double) = TILE_PX * 2.0.pow(zoom)

    /** Tiles are drawn at the nearest whole zoom and scaled by at most ~1.41 either way. */
    fun tileZoom(zoom: Double) = zoom.roundToInt().coerceIn(MIN_ZOOM, MAX_ZOOM)

    /** Data zoom used to draw display zoom [z]: z8 up to 10, z11 up to 13, z14 beyond (overzoomed). */
    fun dataZoom(z: Int): Int = when {
        z < MIN_MAP_ZOOM -> -1
        z <= 10 -> 8
        z <= 13 -> 11
        else -> 14
    }

    /** Zoom at which the box [x0,y0]-[x1,y1] just fits in [widthPx] x [heightPx]. */
    fun fitZoom(x0: Double, y0: Double, x1: Double, y1: Double, widthPx: Float, heightPx: Float): Double {
        val w = (x1 - x0).coerceAtLeast(1e-9)
        val h = (y1 - y0).coerceAtLeast(1e-9)
        val z = minOf(log2(widthPx / (w * TILE_PX)), log2(heightPx / (h * TILE_PX)))
        return z.coerceIn(MIN_ZOOM.toDouble(), MAX_ZOOM.toDouble())
    }

}
