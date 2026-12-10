package com.gauthierhien.trails.corridor

import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/** One map tile: OpenMapTiles vectors (z8, z11, z14) or Terrarium terrain (z12). */
data class TileKey(val kind: Kind, val z: Int, val x: Int, val y: Int) {
    enum class Kind { Vector, Terrain }

    /** Path under the tiles folder. Vector tiles are stored as received (normally gzip). */
    val path: String
        get() = when (kind) {
            Kind.Vector -> "omt/$z/$x/$y.pbf.gz"
            Kind.Terrain -> "dem/$z/$x/$y.png"
        }

    fun parent(zoom: Int, kind: Kind = this.kind): TileKey {
        require(zoom <= z)
        val shift = z - zoom
        return TileKey(kind, zoom, x shr shift, y shr shift)
    }
}

/** Web Mercator tile coordinates. */
object TileMath {
    fun x(lon: Double, z: Int): Int = clamp(floor((lon + 180.0) / 360.0 * (1 shl z)).toInt(), z)

    fun y(lat: Double, z: Int): Int {
        val r = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        return clamp(floor((1.0 - ln(tan(r) + 1.0 / kotlin.math.cos(r)) / PI) / 2.0 * (1 shl z)).toInt(), z)
    }

    private fun clamp(v: Int, z: Int) = v.coerceIn(0, (1 shl z) - 1)
}
