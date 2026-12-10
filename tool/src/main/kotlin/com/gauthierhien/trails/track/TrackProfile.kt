package com.gauthierhien.trails.track

import com.gauthierhien.trails.gpx.GpxDocument
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream

class Waypoint(val lat: Double, val lon: Double, val name: String?)

/**
 * A track ready for the map and for Follow: simplified points with, for each one, the distance,
 * climb (D+) and descent (D-) accumulated from the start. Remaining values at any point are a
 * subtraction, so Follow costs nothing per GPS fix beyond finding the nearest point.
 *
 * Distance, climb and descent are measured on the full-resolution file, then sampled at the
 * kept points, so simplification doesn't change the totals.
 */
class TrackProfile(
    val lat: DoubleArray,
    val lon: DoubleArray,
    /** Metres, NaN where unknown. */
    val ele: FloatArray,
    val cumDistM: FloatArray,
    val cumGainM: FloatArray,
    val cumLossM: FloatArray,
    val waypoints: List<Waypoint>,
    val activity: Activity = Activity.Walk,
    /** Seconds from the start, taken from the file's own times; null when it has none. */
    val cumTimeS: FloatArray? = null,
) {
    val size get() = lat.size
    val distanceM get() = cumDistM.last()
    val gainM get() = cumGainM.last()
    val lossM get() = cumLossM.last()
    val hasElevation get() = ele.count { !it.isNaN() } * 2 >= ele.size

    /** Distance and climb left from point [index]; [reversed] walks the track end to start. */
    fun remainingDistanceM(index: Int, reversed: Boolean) =
        if (reversed) cumDistM[index] else distanceM - cumDistM[index]

    fun remainingGainM(index: Int, reversed: Boolean) =
        if (reversed) cumLossM[index] else gainM - cumGainM[index]

    fun remainingLossM(index: Int, reversed: Boolean) =
        if (reversed) cumGainM[index] else lossM - cumLossM[index]

    /** True when the time comes from the file (a planner's estimate or a recording). */
    val timeFromFile get() = cumTimeS != null

    val durationS: Double get() = remainingTimeS(0, reversed = false)

    /**
     * Time left from point [index]. The file's own times when it has them and the track is walked
     * in its direction; otherwise the standard pace for the track's activity.
     */
    fun remainingTimeS(index: Int, reversed: Boolean): Double {
        val times = cumTimeS
        if (times != null && !reversed) return (times.last() - times[index]).toDouble()
        return activity.estimateS(
            remainingDistanceM(index, reversed).toDouble(),
            remainingGainM(index, reversed).toDouble(),
            remainingLossM(index, reversed).toDouble(),
        )
    }

    /**
     * The same track with elevation from the relief model at every point, for files without any.
     * The model is smooth already, so climb and descent only need a 10 m hysteresis.
     */
    fun withModelElevation(elevationAt: (lat: Double, lon: Double) -> Float?): TrackProfile? {
        val e = DoubleArray(size)
        for (i in 0 until size) e[i] = elevationAt(lat[i], lon[i])?.toDouble() ?: return null
        val dist = DoubleArray(size) { cumDistM[it].toDouble() }
        val (gain, loss) = climbAndDescent(dist, e, 0.0, MODEL_THRESHOLD_M)
        return TrackProfile(
            lat, lon, FloatArray(size) { e[it].toFloat() }, cumDistM,
            FloatArray(size) { gain[it].toFloat() }, FloatArray(size) { loss[it].toFloat() },
            waypoints, activity, cumTimeS,
        )
    }

    fun write(out: OutputStream) {
        DataOutputStream(out.buffered()).run {
            writeInt(MAGIC)
            writeInt(VERSION)
            writeInt(size)
            for (i in 0 until size) {
                writeDouble(lat[i]); writeDouble(lon[i]); writeFloat(ele[i])
                writeFloat(cumDistM[i]); writeFloat(cumGainM[i]); writeFloat(cumLossM[i])
            }
            writeInt(waypoints.size)
            waypoints.forEach {
                writeDouble(it.lat); writeDouble(it.lon); writeUTF(it.name.orEmpty())
            }
            writeInt(activity.ordinal)
            writeBoolean(cumTimeS != null)
            cumTimeS?.forEach { writeFloat(it) }
            flush()
        }
    }

    companion object {
        private const val MAGIC = 0x54524B31 // "TRK1"
        private const val VERSION = 2
        const val SIMPLIFY_TOLERANCE_M = 3.0
        /** Elevation is averaged over this distance before counting, to absorb GPS noise. */
        const val ELEVATION_WINDOW_M = 100.0
        const val ELEVATION_THRESHOLD_M = 1.0
        const val CLEAN_THRESHOLD_M = 0.5
        const val CLEAN_NOISE_M = 1.5
        const val MODEL_THRESHOLD_M = 10.0

        /** Median of |second difference| of elevation: ~0.3–0.9 m for planned routes, several m for GPS. */
        fun elevationNoiseM(ele: DoubleArray): Double {
            val e = ele.filter { !it.isNaN() }
            if (e.size < 3) return 0.0
            val d = DoubleArray(e.size - 2) { kotlin.math.abs(e[it] - 2 * e[it + 1] + e[it + 2]) }
            d.sort()
            return d[d.size / 2]
        }

        fun read(input: InputStream): TrackProfile? = runCatching {
            DataInputStream(input.buffered()).run {
                if (readInt() != MAGIC || readInt() != VERSION) return null
                val n = readInt()
                val lat = DoubleArray(n); val lon = DoubleArray(n); val ele = FloatArray(n)
                val d = FloatArray(n); val g = FloatArray(n); val l = FloatArray(n)
                for (i in 0 until n) {
                    lat[i] = readDouble(); lon[i] = readDouble(); ele[i] = readFloat()
                    d[i] = readFloat(); g[i] = readFloat(); l[i] = readFloat()
                }
                val waypoints = List(readInt()) {
                    Waypoint(readDouble(), readDouble(), readUTF().ifEmpty { null })
                }
                val activity = Activity.entries.getOrElse(readInt()) { Activity.Walk }
                val times = if (readBoolean()) FloatArray(n) { readFloat() } else null
                TrackProfile(lat, lon, ele, d, g, l, waypoints, activity, times)
            }
        }.getOrNull()

        fun from(doc: GpxDocument): TrackProfile {
            val points = doc.points
            val n = points.size
            val lat = DoubleArray(n) { points[it].lat }
            val lon = DoubleArray(n) { points[it].lon }
            val ele = DoubleArray(n) { points[it].ele ?: Double.NaN }
            // Some apps write <ele>0</ele> everywhere when they have no elevation.
            if (ele.none { !it.isNaN() && it != 0.0 }) ele.fill(Double.NaN)

            val dist = DoubleArray(n)
            for (i in 1 until n) {
                // Segments of one file are joined: a jump between segments still counts, as you
                // walk it, unless the points are identical.
                dist[i] = dist[i - 1] + Geo.distanceM(lat[i - 1], lon[i - 1], lat[i], lon[i])
            }
            // Planned routes (Komoot, Strava…) carry clean elevation from a terrain model: count
            // it almost as is. Recorded tracks carry GPS or barometer noise: smooth it first.
            val clean = elevationNoiseM(ele) < CLEAN_NOISE_M
            val (gain, loss) = if (clean) {
                climbAndDescent(dist, ele, 0.0, CLEAN_THRESHOLD_M)
            } else {
                climbAndDescent(dist, ele, ELEVATION_WINDOW_M, ELEVATION_THRESHOLD_M)
            }
            val times = fileTimes(points, dist)

            val keep = Geo.simplify(lat, lon, SIMPLIFY_TOLERANCE_M)
            return TrackProfile(
                lat = DoubleArray(keep.size) { lat[keep[it]] },
                lon = DoubleArray(keep.size) { lon[keep[it]] },
                ele = FloatArray(keep.size) { ele[keep[it]].toFloat() },
                cumDistM = FloatArray(keep.size) { dist[keep[it]].toFloat() },
                cumGainM = FloatArray(keep.size) { gain[keep[it]].toFloat() },
                cumLossM = FloatArray(keep.size) { loss[keep[it]].toFloat() },
                waypoints = doc.waypoints.map { Waypoint(it.lat, it.lon, it.name) },
                activity = Activity.fromGpxType(doc.activity),
                cumTimeS = times?.let { t -> FloatArray(keep.size) { t[keep[it]].toFloat() } },
            )
        }

        /**
         * Seconds from the first point, when every point has a time and they move forward over
         * a plausible span (a minute to 30 days). Otherwise null, and the standard pace is used.
         */
        fun fileTimes(points: List<com.gauthierhien.trails.gpx.GpxPoint>, dist: DoubleArray): DoubleArray? {
            if (points.isEmpty() || points.any { it.timeMs == null }) return null
            val t0 = points.first().timeMs!!
            val out = DoubleArray(points.size) { (points[it].timeMs!! - t0) / 1_000.0 }
            for (i in 1 until out.size) if (out[i] < out[i - 1]) return null
            val total = out.last()
            if (total < 60 || total > 30 * 86_400 || dist.last() <= 0) return null
            return out
        }

        /**
         * Cumulative climb and descent. Elevation is first averaged over [windowM] of distance,
         * which absorbs GPS noise without flattening real hills; then a change only counts once
         * it reaches [threshold] metres from the last turning point. Points without elevation
         * are skipped.
         */
        fun climbAndDescent(
            dist: DoubleArray,
            ele: DoubleArray,
            windowM: Double,
            threshold: Double,
        ): Pair<DoubleArray, DoubleArray> {
            val smooth = smoothByDistance(dist, ele, windowM)
            val gain = DoubleArray(ele.size)
            val loss = DoubleArray(ele.size)
            var ref = Double.NaN
            var g = 0.0
            var l = 0.0
            for (i in ele.indices) {
                val e = smooth[i]
                if (!e.isNaN()) {
                    if (ref.isNaN()) {
                        ref = e
                    } else if (e - ref >= threshold) {
                        g += e - ref; ref = e
                    } else if (ref - e >= threshold) {
                        l += ref - e; ref = e
                    }
                }
                gain[i] = g
                loss[i] = l
            }
            return gain to loss
        }

        /** Centred moving average over [windowM] of distance; NaN stays NaN and is ignored. */
        fun smoothByDistance(dist: DoubleArray, ele: DoubleArray, windowM: Double): DoubleArray {
            val n = ele.size
            val out = DoubleArray(n) { Double.NaN }
            if (windowM <= 0) return ele.copyOf()
            val half = windowM / 2
            var lo = 0
            var hi = -1
            var sum = 0.0
            var count = 0
            for (i in 0 until n) {
                while (hi + 1 < n && dist[hi + 1] - dist[i] <= half) {
                    hi++
                    if (!ele[hi].isNaN()) { sum += ele[hi]; count++ }
                }
                while (dist[i] - dist[lo] > half) {
                    if (!ele[lo].isNaN()) { sum -= ele[lo]; count-- }
                    lo++
                }
                if (!ele[i].isNaN() && count > 0) out[i] = sum / count
            }
            return out
        }
    }
}
