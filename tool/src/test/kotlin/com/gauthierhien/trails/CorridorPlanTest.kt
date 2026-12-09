package com.gauthierhien.trails

import com.gauthierhien.trails.corridor.CorridorPlan
import com.gauthierhien.trails.corridor.TileKey
import com.gauthierhien.trails.corridor.TileMath
import com.gauthierhien.trails.track.Geo
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CorridorPlanTest {

    /** A track as points with cumulative distance. */
    private fun track(points: List<Pair<Double, Double>>): Triple<DoubleArray, DoubleArray, FloatArray> {
        val lat = DoubleArray(points.size) { points[it].first }
        val lon = DoubleArray(points.size) { points[it].second }
        val cum = FloatArray(points.size)
        for (i in 1 until points.size) cum[i] = cum[i - 1] + Geo.distanceM(lat[i - 1], lon[i - 1], lat[i], lon[i]).toFloat()
        return Triple(lat, lon, cum)
    }

    private fun plan(points: List<Pair<Double, Double>>) = track(points).let { (a, b, c) -> CorridorPlan.build(a, b, c) }

    /** About 40 km due north from Chambéry, one point every ~100 m. */
    private val straight = (0..400).map { 45.57 + it * 0.0009 to 5.92 }

    @Test
    fun `tile math matches known tiles`() {
        assertEquals(8461, TileMath.x(5.92, 14))
        assertEquals(5861, TileMath.y(45.5, 14))
        assertEquals(5856, TileMath.y(45.57, 14))
        assertEquals(0, TileMath.x(-180.0, 8))
        assertEquals(255, TileMath.x(180.0, 8))
    }

    @Test
    fun `straight 40 km track needs about a hundred detail tiles`() {
        val p = plan(straight)
        val detail = p.tiles.count { it.key.kind == TileKey.Kind.Vector && it.key.z == 14 }
        val terrain = p.tiles.count { it.key.kind == TileKey.Kind.Terrain }
        assertTrue(detail in 60..140, "detail=$detail")
        assertTrue(terrain in 6..30, "terrain=$terrain")
        assertEquals(2_000.0, p.bufferM)
        assertEquals(p.tiles.size, p.keys.size, "no duplicates")
    }

    @Test
    fun `overview zooms come first, then tiles in the order the track meets them`() {
        val p = plan(straight)
        val firstDetail = p.tiles.indexOfFirst { it.key.z == 14 || it.key.kind == TileKey.Kind.Terrain }
        assertTrue(p.tiles.take(firstDetail).all { it.key.kind == TileKey.Kind.Vector && it.key.z in setOf(8, 11) })
        assertTrue(p.tiles.take(firstDetail).map { it.key.z }.zipWithNext().all { (a, b) -> a <= b }, "z8 before z11")
        val along = p.tiles.drop(firstDetail).map { it.alongM }
        assertEquals(along.sorted(), along)
        // The band reaches 2 km ahead, so the last tiles are met before the end.
        assertEquals(p.lengthM, p.tiles.last().alongM, p.bufferM + 1_500)
    }

    @Test
    fun `every point of a winding track is inside the corridor, with its parents and terrain`() {
        // A spiral, so the track crosses tile edges in every direction.
        val pts = (0..600).map { i ->
            val a = i * 0.05
            val r = 0.0002 * i
            45.0 + r * sin(a) to 6.0 + r * cos(a) / cos(Math.toRadians(45.0))
        }
        val p = plan(pts)
        for ((la, lo) in pts) {
            val k = TileKey(TileKey.Kind.Vector, 14, TileMath.x(lo, 14), TileMath.y(la, 14))
            assertTrue(k in p.keys, "missing $k")
            assertTrue(k.parent(11) in p.keys && k.parent(8) in p.keys)
            assertTrue(k.parent(12, TileKey.Kind.Terrain) in p.keys)
        }
        // 2 km beside the track is covered too.
        val (mx, _) = Geo.metresPerDegree(45.0)
        val side = TileKey(TileKey.Kind.Vector, 14, TileMath.x(6.0 + 1_900 / mx, 14), TileMath.y(45.0, 14))
        assertTrue(side in p.keys)
    }

    @Test
    fun `long tracks use a narrower band`() {
        val long = (0..2_300).map { 43.0 + it * 0.0009 to 5.0 } // about 230 km
        assertEquals(1_000.0, plan(long).bufferM)
    }

    @Test
    fun `ready distance is where the first missing tile is needed`() {
        val p = plan(straight)
        assertEquals(0.0, p.readyToM { false })
        assertEquals(p.lengthM, p.readyToM { true })
        val cut = p.tiles.indexOfFirst { it.alongM > 10_000 }
        val have = p.tiles.take(cut).map { it.key }.toSet()
        assertEquals(p.tiles[cut].alongM, p.readyToM { it in have })
    }

    @Test
    fun `single point track still plans its surroundings`() {
        val p = plan(listOf(45.57 to 5.92))
        assertTrue(p.tiles.any { it.key.z == 14 })
        assertEquals(0.0, p.lengthM)
    }
}
