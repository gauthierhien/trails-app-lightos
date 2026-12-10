package com.gauthierhien.trails.follow

import com.gauthierhien.trails.track.Geo
import com.gauthierhien.trails.track.TrackProfile
import kotlin.math.abs
import kotlin.math.sqrt

/** Where a position falls on the track. */
data class Snap(
    /** Segment from point [index] to [index] + 1, at fraction [t]. */
    val index: Int,
    val t: Double,
    /** Distance from the position to the track. */
    val offTrackM: Double,
    /** Distance from the file's first point to the snapped point. */
    val alongM: Double,
)

/**
 * Snaps GPS positions to the track. The search stays in a window around the last snap, leaning
 * forward in the walked direction, so loops (start = end) and out-and-backs (same path twice)
 * pick the right pass. Beyond [FAR_M] from that window it searches the whole track.
 */
class Snapper(private val profile: TrackProfile, private val reversed: Boolean, startAlongM: Double? = null) {
    private val n = profile.size
    private val mx: Double
    private val my: Double
    private val x: DoubleArray
    private val y: DoubleArray

    /** Last snap's distance from the file's first point; null until the first fix. */
    var lastAlongM: Double? = startAlongM
        private set

    init {
        val (a, b) = Geo.metresPerDegree(profile.lat.average())
        mx = a; my = b
        x = DoubleArray(n) { profile.lon[it] * mx }
        y = DoubleArray(n) { profile.lat[it] * my }
    }

    fun snap(lat: Double, lon: Double): Snap? {
        if (n < 2) return null
        val px = lon * mx
        val py = lat * my
        val last = lastAlongM
        val best = if (last == null) {
            // First fix: nearest anywhere, ties going to the start of the walk (a loop's start, not its end).
            search(px, py, 0, n - 2) { s -> walked(s.alongM) * 1e-6 }
        } else {
            val lo = if (reversed) last - WINDOW_AHEAD_M else last - WINDOW_BEHIND_M
            val hi = if (reversed) last + WINDOW_BEHIND_M else last + WINDOW_AHEAD_M
            val local = search(px, py, segmentAt(lo), segmentAt(hi)) { s ->
                // Going backward costs a little, so a junction or a tight turn prefers moving on.
                val back = if (reversed) s.alongM - last else last - s.alongM
                if (back > 0) back * BACK_PENALTY else 0.0
            }
            if (local != null && local.offTrackM <= FAR_M) local
            else search(px, py, 0, n - 2) { s -> abs(s.alongM - last) * 1e-6 }
        } ?: return null
        lastAlongM = best.alongM
        return best
    }

    /** Distance walked so far at [alongM], in the walked direction. */
    fun walked(alongM: Double) = if (reversed) profile.distanceM - alongM else alongM

    private fun segmentAt(alongM: Double): Int {
        val d = profile.cumDistM
        var lo = 0
        var hi = n - 1
        val target = alongM.toFloat()
        if (target <= d[0]) return 0
        if (target >= d[n - 1]) return n - 2
        while (hi - lo > 1) { val m = (lo + hi) ushr 1; if (d[m] <= target) lo = m else hi = m }
        return lo.coerceIn(0, n - 2)
    }

    private inline fun search(px: Double, py: Double, from: Int, to: Int, cost: (Snap) -> Double): Snap? {
        var best: Snap? = null
        var bestScore = Double.MAX_VALUE
        for (i in from..to) {
            val ax = x[i]; val ay = y[i]; val bx = x[i + 1]; val by = y[i + 1]
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
            val cx = ax + t * dx - px; val cy = ay + t * dy - py
            val dist = sqrt(cx * cx + cy * cy)
            val along = profile.cumDistM[i] + t * (profile.cumDistM[i + 1] - profile.cumDistM[i])
            val s = Snap(i, t, dist, along)
            val score = dist + cost(s)
            if (score < bestScore) { bestScore = score; best = s }
        }
        return best
    }

    companion object {
        const val WINDOW_AHEAD_M = 2_000.0
        const val WINDOW_BEHIND_M = 300.0
        const val BACK_PENALTY = 0.5
        /** Beyond this from the windowed track, search the whole track. */
        const val FAR_M = 200.0
        /** Beyond this the walker is shown as off track. */
        const val OFF_TRACK_M = 75.0
    }
}

/** Distance and climb left from [snap], in the walked direction. */
fun TrackProfile.remaining(snap: Snap, reversed: Boolean): Pair<Double, Double> {
    val i = snap.index
    fun lerp(a: FloatArray) = a[i] + snap.t * (a[i + 1] - a[i])
    val along = snap.alongM
    return if (reversed) {
        along to lerp(cumLossM)
    } else {
        (distanceM - along) to (gainM - lerp(cumGainM))
    }
}
