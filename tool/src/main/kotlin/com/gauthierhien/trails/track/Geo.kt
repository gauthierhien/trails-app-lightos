package com.gauthierhien.trails.track

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    private const val EARTH_RADIUS_M = 6_371_008.8

    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).let { it * it } +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /** Metres per degree of longitude and latitude around [lat], for small local projections. */
    fun metresPerDegree(lat: Double): Pair<Double, Double> {
        val perLat = Math.toRadians(1.0) * EARTH_RADIUS_M
        return perLat * cos(Math.toRadians(lat)) to perLat
    }

    /**
     * Douglas-Peucker on a local flat projection. Returns the indices to keep, first and last
     * always included. Iterative, so 50k-point files don't overflow the stack.
     */
    fun simplify(lat: DoubleArray, lon: DoubleArray, toleranceM: Double): IntArray {
        val n = lat.size
        if (n <= 2) return IntArray(n) { it }
        val (mx, my) = metresPerDegree(lat.average())
        val x = DoubleArray(n) { lon[it] * mx }
        val y = DoubleArray(n) { lat[it] * my }
        val keep = BooleanArray(n)
        keep[0] = true
        keep[n - 1] = true
        val stack = ArrayDeque<Long>()
        stack.addLast(pack(0, n - 1))
        val tol2 = toleranceM * toleranceM
        while (stack.isNotEmpty()) {
            val range = stack.removeLast()
            val a = (range ushr 32).toInt()
            val b = range.toInt()
            if (b - a < 2) continue
            var maxD = -1.0
            var maxI = -1
            for (k in a + 1 until b) {
                val d = segmentDistanceSq(x[k], y[k], x[a], y[a], x[b], y[b])
                if (d > maxD) {
                    maxD = d
                    maxI = k
                }
            }
            if (maxD > tol2) {
                keep[maxI] = true
                stack.addLast(pack(a, maxI))
                stack.addLast(pack(maxI, b))
            }
        }
        return (0 until n).filter { keep[it] }.toIntArray()
    }

    /** Squared distance from p to segment ab, in projected units. */
    fun segmentDistanceSq(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
        val cx = ax + t * dx - px
        val cy = ay + t * dy - py
        return cx * cx + cy * cy
    }

    private fun pack(a: Int, b: Int): Long = (a.toLong() shl 32) or (b.toLong() and 0xffffffffL)
}
