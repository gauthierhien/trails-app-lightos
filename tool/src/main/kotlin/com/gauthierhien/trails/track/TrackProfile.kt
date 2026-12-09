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
            flush()
        }
    }

    companion object {
        private const val MAGIC = 0x54524B31 // "TRK1"
        private const val VERSION = 1
        const val SIMPLIFY_TOLERANCE_M = 3.0
        const val ELEVATION_THRESHOLD_M = 3.0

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
                TrackProfile(lat, lon, ele, d, g, l, waypoints)
            }
        }.getOrNull()

        fun from(doc: GpxDocument): TrackProfile {
            val points = doc.points
            val n = points.size
            val lat = DoubleArray(n) { points[it].lat }
            val lon = DoubleArray(n) { points[it].lon }
            val ele = DoubleArray(n) { points[it].ele ?: Double.NaN }

            val dist = DoubleArray(n)
            for (i in 1 until n) {
                // Segments of one file are joined: a jump between segments still counts, as you
                // walk it, unless the points are identical.
                dist[i] = dist[i - 1] + Geo.distanceM(lat[i - 1], lon[i - 1], lat[i], lon[i])
            }
            val (gain, loss) = climbAndDescent(ele, ELEVATION_THRESHOLD_M)

            val keep = Geo.simplify(lat, lon, SIMPLIFY_TOLERANCE_M)
            return TrackProfile(
                lat = DoubleArray(keep.size) { lat[keep[it]] },
                lon = DoubleArray(keep.size) { lon[keep[it]] },
                ele = FloatArray(keep.size) { ele[keep[it]].toFloat() },
                cumDistM = FloatArray(keep.size) { dist[keep[it]].toFloat() },
                cumGainM = FloatArray(keep.size) { gain[keep[it]].toFloat() },
                cumLossM = FloatArray(keep.size) { loss[keep[it]].toFloat() },
                waypoints = doc.waypoints.map { Waypoint(it.lat, it.lon, it.name) },
            )
        }

        /**
         * Cumulative climb and descent with hysteresis: a change only counts once the elevation
         * has moved [threshold] metres from the last turning point, so GPS noise doesn't inflate
         * the D+. Points without elevation are skipped.
         */
        fun climbAndDescent(ele: DoubleArray, threshold: Double): Pair<DoubleArray, DoubleArray> {
            val gain = DoubleArray(ele.size)
            val loss = DoubleArray(ele.size)
            var ref = Double.NaN
            var g = 0.0
            var l = 0.0
            for (i in ele.indices) {
                val e = ele[i]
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
    }
}
