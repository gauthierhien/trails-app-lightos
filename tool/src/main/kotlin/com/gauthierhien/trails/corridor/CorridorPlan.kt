package com.gauthierhien.trails.corridor

import com.gauthierhien.trails.track.Geo

/** A tile to fetch, with the distance along the track from which it's needed. */
data class PlannedTile(val key: TileKey, val alongM: Double)

/**
 * The tiles covering a band around a track, in download order: the overview zooms (z8, z11)
 * first, then z14 and terrain in the order the track meets them. Because a download fills this
 * list from the front, a partial download is a map that's ready up to some kilometre.
 */
class CorridorPlan(val tiles: List<PlannedTile>, val lengthM: Double, val bufferM: Double) {

    val keys: Set<TileKey> by lazy { tiles.mapTo(HashSet()) { it.key } }

    /** Distance along the track up to which every needed tile is in [has]. */
    fun readyToM(has: (TileKey) -> Boolean): Double =
        tiles.firstOrNull { !has(it.key) }?.alongM ?: lengthM

    fun estimateBytes(missing: Collection<PlannedTile> = tiles): Long = missing.sumOf {
        if (it.key.kind == TileKey.Kind.Vector) TileSources.TYPICAL_VECTOR_BYTES else TileSources.TYPICAL_TERRAIN_BYTES
    }

    companion object {
        const val DETAIL_ZOOM = 14
        const val TERRAIN_ZOOM = 12
        val OVERVIEW_ZOOMS = intArrayOf(8, 11)
        const val SAMPLE_STEP_M = 200.0
        const val BUFFER_M = 2_000.0
        const val LONG_TRACK_BUFFER_M = 1_000.0
        const val LONG_TRACK_M = 200_000.0

        /** [lat]/[lon] are the track's points, [cumDistM] the distance from the start at each. */
        fun build(lat: DoubleArray, lon: DoubleArray, cumDistM: FloatArray): CorridorPlan {
            require(lat.isNotEmpty() && lat.size == lon.size && lat.size == cumDistM.size)
            val length = cumDistM.last().toDouble()
            val buffer = if (length > LONG_TRACK_M) LONG_TRACK_BUFFER_M else BUFFER_M

            val detail = LinkedHashMap<TileKey, Double>()
            val terrain = LinkedHashMap<TileKey, Double>()
            val overview = LinkedHashSet<TileKey>()

            forEachSample(lat, lon, cumDistM) { la, lo, along ->
                val (mx, my) = Geo.metresPerDegree(la)
                val dLat = buffer / my
                val dLon = buffer / mx
                val z = DETAIL_ZOOM
                val x0 = TileMath.x(lo - dLon, z); val x1 = TileMath.x(lo + dLon, z)
                val y0 = TileMath.y(la + dLat, z); val y1 = TileMath.y(la - dLat, z)
                for (x in x0..x1) for (y in y0..y1) {
                    val k = TileKey(TileKey.Kind.Vector, z, x, y)
                    if (k !in detail) {
                        detail[k] = along
                        OVERVIEW_ZOOMS.forEach { overview.add(k.parent(it)) }
                        val t = k.parent(TERRAIN_ZOOM, TileKey.Kind.Terrain)
                        if (t !in terrain) terrain[t] = along
                    }
                }
            }

            val ordered = ArrayList<PlannedTile>(overview.size + detail.size + terrain.size)
            overview.sortedBy { it.z }.forEach { ordered.add(PlannedTile(it, 0.0)) }
            (detail.entries + terrain.entries)
                .sortedWith(compareBy({ it.value }, { it.key.kind }))
                .forEach { ordered.add(PlannedTile(it.key, it.value)) }
            return CorridorPlan(ordered, length, buffer)
        }

        /** Calls [block] every [SAMPLE_STEP_M] along the track, plus at both ends. */
        private inline fun forEachSample(
            lat: DoubleArray, lon: DoubleArray, cum: FloatArray,
            block: (Double, Double, Double) -> Unit,
        ) {
            block(lat[0], lon[0], 0.0)
            var next = SAMPLE_STEP_M
            for (i in 1 until lat.size) {
                val a = cum[i - 1].toDouble()
                val b = cum[i].toDouble()
                while (next <= b) {
                    val t = if (b > a) (next - a) / (b - a) else 0.0
                    block(lat[i - 1] + (lat[i] - lat[i - 1]) * t, lon[i - 1] + (lon[i] - lon[i - 1]) * t, next)
                    next += SAMPLE_STEP_M
                }
            }
            block(lat.last(), lon.last(), cum.last().toDouble())
        }
    }
}
