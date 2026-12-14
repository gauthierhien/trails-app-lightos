package com.gauthierhien.trails.follow

import com.gauthierhien.trails.track.Geo
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * The walking direction, from GPS fixes only (the SDK gives no compass and no heading). A new
 * direction is taken once the walker is [minMoveM] from where the last one was measured, so the
 * 20 to 40 m jumps of a standing fix move it little and a stop keeps the last one.
 */
class Course(private val minMoveM: Double = 25.0) {
    private var fromLat = Double.NaN
    private var fromLon = Double.NaN

    /** Radians clockwise from north, or null until the walker has moved far enough. */
    var bearing: Double? = null
        private set

    fun update(lat: Double, lon: Double): Double? {
        if (fromLat.isNaN()) { fromLat = lat; fromLon = lon; return bearing }
        if (Geo.distanceM(fromLat, fromLon, lat, lon) >= minMoveM) {
            bearing = bearing(fromLat, fromLon, lat, lon)
            fromLat = lat; fromLon = lon
        }
        return bearing
    }

    companion object {
        /** Initial bearing from point 1 to point 2, radians clockwise from north. */
        fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2)
            val dl = Math.toRadians(lon2 - lon1)
            return atan2(sin(dl) * cos(p2), cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl))
        }
    }
}
