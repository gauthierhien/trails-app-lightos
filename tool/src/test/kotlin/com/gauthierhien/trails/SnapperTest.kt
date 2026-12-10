package com.gauthierhien.trails

import com.gauthierhien.trails.follow.Snapper
import com.gauthierhien.trails.follow.remaining
import com.gauthierhien.trails.track.Geo
import com.gauthierhien.trails.track.TrackProfile
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SnapperTest {
    private val lat0 = 45.0
    private val lon0 = 6.0
    private val mx = Geo.metresPerDegree(lat0).first
    private val my = Geo.metresPerDegree(lat0).second

    /** Track through points given in metres east/north of (lat0, lon0), climbing [climbPerM]. */
    private fun track(points: List<Pair<Double, Double>>, climbPerM: Float = 0.1f): TrackProfile {
        val n = points.size
        val lat = DoubleArray(n) { lat0 + points[it].second / my }
        val lon = DoubleArray(n) { lon0 + points[it].first / mx }
        val dist = FloatArray(n)
        for (i in 1 until n) dist[i] = dist[i - 1] + Geo.distanceM(lat[i - 1], lon[i - 1], lat[i], lon[i]).toFloat()
        return TrackProfile(lat, lon, FloatArray(n) { 1000f + dist[it] * climbPerM }, dist,
            FloatArray(n) { dist[it] * climbPerM }, FloatArray(n), emptyList())
    }

    private fun at(e: Double, nth: Double) = (lat0 + nth / my) to (lon0 + e / mx)

    /** A 1 km radius circle starting and ending at its east point, counter-clockwise. */
    private val loop = track((0..360 step 5).map { a -> val r = Math.toRadians(a.toDouble()); 1000 * cos(r) to 1000 * sin(r) })

    @Test
    fun `loop start snaps to the beginning, not the end`() {
        val s = Snapper(loop, reversed = false)
        val (lat, lon) = at(1000.0, 5.0)
        assertTrue(s.snap(lat, lon)!!.alongM < 100)
    }

    @Test
    fun `loop walked to the end finishes at the end`() {
        val s = Snapper(loop, reversed = false)
        for (a in 0..360 step 10) {
            val r = Math.toRadians(a.toDouble())
            val (lat, lon) = at(1010 * cos(r), 1010 * sin(r))
            s.snap(lat, lon)
        }
        assertEquals(loop.distanceM.toDouble(), s.lastAlongM!!, 60.0)
        val last = s.snap(at(1000.0, 0.0).first, at(1000.0, 0.0).second)!!
        assertTrue(loop.remaining(last, reversed = false).first < 60)
    }

    @Test
    fun `reversed loop starts at the end of the file`() {
        val s = Snapper(loop, reversed = true)
        val (lat, lon) = at(1000.0, -5.0)
        val snap = s.snap(lat, lon)!!
        assertTrue(snap.alongM > loop.distanceM - 100)
        val (left, climb) = loop.remaining(snap, reversed = true)
        assertTrue(left > loop.distanceM - 100)
        assertEquals(0.0, climb, 1.0) // the file only climbs, so walking it back only descends
    }

    /** Out 2 km east, back on the same line, 10 m apart. */
    private val outAndBack = track((0..20).map { it * 100.0 to 0.0 } + (19 downTo 0).map { it * 100.0 to 10.0 })

    @Test
    fun `out-and-back keeps the pass it's on`() {
        val s = Snapper(outAndBack, reversed = false)
        // Walk out along y = 5 (between both passes): stays on the way out.
        for (e in 0..2000 step 100) s.snap(at(e.toDouble(), 5.0).first, at(e.toDouble(), 5.0).second)
        assertTrue(s.lastAlongM!! in 1900.0..2100.0)
        // Walk back: moves on to the return pass instead of jumping back to the start.
        for (e in 2000 downTo 500 step 100) s.snap(at(e.toDouble(), 5.0).first, at(e.toDouble(), 5.0).second)
        assertTrue(s.lastAlongM!! in 3300.0..3700.0, "along ${s.lastAlongM}")
    }

    @Test
    fun `off track distance and recovery from far away`() {
        val s = Snapper(outAndBack, reversed = false)
        s.snap(at(0.0, 0.0).first, at(0.0, 0.0).second)
        val off = s.snap(at(500.0, 320.0).first, at(500.0, 320.0).second)
        assertNotNull(off)
        assertEquals(310.0, off.offTrackM, 15.0)
        // Back on the track far ahead (a shortcut): found by the global search.
        val back = s.snap(at(1800.0, 0.0).first, at(1800.0, 0.0).second)!!
        assertTrue(back.offTrackM < 5)
        assertEquals(1800.0, back.alongM, 20.0)
    }

    @Test
    fun `remaining distance and climb`() {
        val line = track((0..10).map { it * 100.0 to 0.0 }, climbPerM = 0.1f)
        val s = Snapper(line, reversed = false)
        val snap = s.snap(at(400.0, 0.0).first, at(400.0, 0.0).second)!!
        val (left, climb) = line.remaining(snap, reversed = false)
        assertEquals(600.0, left, 2.0)
        assertEquals(60.0, climb, 1.0)
    }
}
