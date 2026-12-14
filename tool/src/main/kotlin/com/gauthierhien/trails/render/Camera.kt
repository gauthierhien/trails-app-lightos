package com.gauthierhien.trails.render

import kotlin.math.cos
import kotlin.math.sin

/**
 * How the map is seen: centre (world units), fractional zoom, [bearing] (radians clockwise from
 * north, the direction at the top of the screen) and [tilt] (radians, 0 = straight down).
 *
 * The ground is a plane viewed through a pinhole camera aimed at the centre, which sits at
 * ([anchorX], [anchorY]) on screen. At the centre one world pixel is one screen pixel, whatever
 * the tilt; farther away things shrink towards a horizon. With no tilt and no bearing this is the
 * plain top-down map.
 */
class Camera(
    val centerX: Double,
    val centerY: Double,
    val zoom: Double,
    val bearing: Double,
    val tilt: Double,
    val width: Float,
    val height: Float,
) {
    val scale = Mercator.worldPx(zoom)
    val anchorX = width / 2.0
    /** The centre moves down the screen as the map tilts, to show more ground ahead. */
    val anchorY = height / 2.0 + height * ANCHOR_DROP * (tilt / MAX_TILT)
    /** Distance from the camera to the centre, in pixels: the strength of the perspective. */
    val focal = height * FOCAL_HEIGHTS

    private val cb = cos(bearing)
    private val sb = sin(bearing)
    private val ct = cos(tilt)
    private val st = sin(tilt)

    /** Depth beyond which nothing is drawn (the far edge of the map, under the horizon). */
    val farDepth = focal * FAR
    val nearDepth = focal * NEAR

    /** Screen y of the far edge, or -inf when the map isn't tilted enough for it to show. */
    val farY: Double = if (st < 1e-6) Double.NEGATIVE_INFINITY else {
        val v = -(FAR - 1) * focal / st
        anchorY + v * ct * focal / farDepth
    }

    /** Ground offset from the centre, in pixels, rotated so the top of the screen is -v. */
    private inline fun <R> ground(wx: Double, wy: Double, f: (Double, Double) -> R): R {
        val dx = (wx - centerX) * scale
        val dy = (wy - centerY) * scale
        return f(dx * cb + dy * sb, -dx * sb + dy * cb)
    }

    /** Depth of world point ([wx], [wy]) from the camera, in pixels. */
    fun depth(wx: Double, wy: Double): Double = ground(wx, wy) { _, v -> focal - v * st }

    /** Writes the screen position of a world point into [out] (NaN behind the camera); returns its depth. */
    fun project(wx: Double, wy: Double, out: FloatArray): Double = ground(wx, wy) { u, v ->
        val z = focal - v * st
        if (z <= 1e-6) { out[0] = Float.NaN; out[1] = Float.NaN } else {
            val k = focal / z
            out[0] = (anchorX + u * k).toFloat()
            out[1] = (anchorY + v * ct * k).toFloat()
        }
        z
    }

    /** World point under screen position ([x], [y]), or null above the horizon. */
    fun unproject(x: Double, y: Double): DoubleArray? {
        val ry = y - anchorY
        val den = focal * ct + ry * st
        if (den <= 1e-6) return null
        val v = ry * focal / den
        val z = focal - v * st
        val u = (x - anchorX) * z / focal
        // Undo the rotation: (u, v) = R(bearing) (dx, dy).
        val dx = u * cb - v * sb
        val dy = u * sb + v * cb
        return doubleArrayOf(centerX + dx / scale, centerY + dy / scale)
    }

    companion object {
        val MAX_TILT = Math.toRadians(60.0)
        private const val ANCHOR_DROP = 0.22
        private const val FOCAL_HEIGHTS = 1.0
        /** Drawn up to this many times the centre's depth; then the map fades into the sky. */
        const val FAR = 9.0
        const val NEAR = 0.15
    }
}
