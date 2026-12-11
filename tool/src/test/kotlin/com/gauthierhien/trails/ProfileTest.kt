package com.gauthierhien.trails

import com.gauthierhien.trails.render.ElevationSeries
import com.gauthierhien.trails.track.TrackProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProfileTest {
    private fun profile(ele: FloatArray): TrackProfile {
        val n = ele.size
        return TrackProfile(DoubleArray(n) { 45.0 }, DoubleArray(n) { 6.0 + it * 0.001 }, ele,
            FloatArray(n) { it * 100f }, FloatArray(n), FloatArray(n), emptyList())
    }

    @Test
    fun `series follows the walked direction and skips missing elevations`() {
        val p = profile(floatArrayOf(1000f, Float.NaN, 1200f, 1300f))
        val fwd = ElevationSeries(p, reversed = false)
        assertEquals(3, fwd.x.size)
        assertEquals(1100f, fwd.at(100.0), 0.1f)
        val back = ElevationSeries(p, reversed = true)
        assertEquals(0.0, back.x.first())
        assertEquals(1300f, back.y.first())
        assertEquals(1300f, back.at(0.0))
        assertEquals(1000f, back.at(300.0))
    }

    @Test
    fun `range rounds out and is never flatter than 100 m`() {
        val (lo, hi) = ElevationSeries(profile(floatArrayOf(1012f, 1030f)), false).range()
        assertTrue(lo <= 1012f && hi >= 1030f)
        assertEquals(100f, hi - lo)
        val (lo2, hi2) = ElevationSeries(profile(floatArrayOf(1012f, 1730f)), false).range()
        assertEquals(1000f, lo2); assertEquals(1750f, hi2)
    }

    @Test
    fun `no elevation gives an empty series`() {
        assertTrue(ElevationSeries(profile(FloatArray(3) { Float.NaN }), false).isEmpty)
    }
}
