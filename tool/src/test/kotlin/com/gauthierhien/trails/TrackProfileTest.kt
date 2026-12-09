package com.gauthierhien.trails

import com.gauthierhien.trails.gpx.GpxDocument
import com.gauthierhien.trails.gpx.GpxPoint
import com.gauthierhien.trails.track.Activity
import com.gauthierhien.trails.track.Geo
import com.gauthierhien.trails.track.TrackProfile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TrackProfileTest {

    private fun line(vararg ele: Double?, stepDeg: Double = 0.001) =
        GpxDocument("t", listOf(ele.mapIndexed { i, e -> GpxPoint(45.0 + i * stepDeg, 6.0, e) }), emptyList())

    @Test
    fun distanceMatchesHaversine() {
        // 0.001° of latitude is about 111.2 m
        val p = TrackProfile.from(line(null, null, null, null, null))
        assertEquals(444.8, p.distanceM.toDouble(), 1.0)
        assertFalse(p.hasElevation)
    }

    @Test
    fun climbIgnoresGpsNoise() {
        // Flat ground recorded every ~11 m with ±1.5 m of jitter: no climb.
        val jitter = List(200) { 100.0 + if (it % 2 == 0) 1.5 else -1.5 }
        assertEquals(0f, TrackProfile.from(line(*jitter.toTypedArray(), stepDeg = 0.0001)).gainM)

        // A steady 200 m climb over ~2.2 km, with the same jitter, keeps its real gain.
        val climb = List(200) { 100.0 + it + if (it % 2 == 0) 1.5 else -1.5 }
        val p = TrackProfile.from(line(*climb.toTypedArray(), stepDeg = 0.0001))
        assertEquals(199.0, p.gainM.toDouble(), 10.0)
        assertEquals(0.0, p.lossM.toDouble(), 2.0)
    }

    @Test
    fun zeroElevationEverywhereMeansNone() {
        assertFalse(TrackProfile.from(line(0.0, 0.0, 0.0)).hasElevation)
    }

    @Test
    fun durationFromFileTimesOtherwiseStandardPace() {
        val t0 = 1_800_000_000_000L
        val timed = GpxDocument(
            "t",
            listOf(List(3) { GpxPoint(45.0 + it * 0.01, 6.0, 100.0, t0 + it * 1_800_000L) }),
            emptyList(),
        )
        val p = TrackProfile.from(timed)
        assertTrue(p.timeFromFile)
        assertEquals(3_600.0, p.durationS, 1.0)
        // Walked backwards, the file's times no longer apply: standard pace.
        assertEquals(Activity.Walk.estimateS(p.distanceM.toDouble(), 0.0, 0.0), p.remainingTimeS(p.size - 1, true), 1.0)

        // DIN 33466: 12 km flat at 4 km/h = 3 h; 600 m up = 2 h -> 3 h + 2 h / 2 = 4 h.
        assertEquals(4 * 3_600.0, Activity.Walk.estimateS(12_000.0, 600.0, 0.0), 1.0)
        assertEquals(Activity.RoadBike, Activity.fromGpxType("racebike"))
        assertEquals(Activity.Walk, Activity.fromGpxType("hike"))
        assertEquals(Activity.Walk, Activity.fromGpxType(null))
    }

    @Test
    fun remainingValuesForwardAndReversed() {
        val p = TrackProfile.from(line(100.0, 200.0, 150.0, 300.0, stepDeg = 0.01))
        val last = p.size - 1
        assertEquals(p.distanceM, p.remainingDistanceM(0, reversed = false))
        assertEquals(0f, p.remainingDistanceM(last, reversed = false))
        assertEquals(250f, p.remainingGainM(0, reversed = false))
        // Walking back from the end, the climbs are the descents of the forward direction.
        assertEquals(50f, p.remainingGainM(last, reversed = true))
        assertEquals(0f, p.remainingGainM(0, reversed = true))
    }

    @Test
    fun simplifyKeepsShapeAndTotals() {
        // A straight line of 1000 points collapses to its two ends; the length doesn't change.
        val straight = GpxDocument("s", listOf(List(1000) { GpxPoint(45.0 + it * 0.0001, 6.0, null) }), emptyList())
        val p = TrackProfile.from(straight)
        assertEquals(2, p.size)
        assertEquals(11_108.0, p.distanceM.toDouble(), 5.0) // 999 steps of 0.0001°

        // A corner is kept.
        val keep = Geo.simplify(doubleArrayOf(45.0, 45.01, 45.01), doubleArrayOf(6.0, 6.0, 6.01), 3.0)
        assertEquals(3, keep.size)
    }

    @Test
    fun loopTrackEndsWhereItStarts() {
        val loop = line(100.0, 150.0, 100.0)
        val pts = loop.points + loop.points.first()
        val p = TrackProfile.from(GpxDocument("loop", listOf(pts), emptyList()))
        assertEquals(50f, p.gainM)
        assertEquals(50f, p.lossM)
    }

    @Test
    fun binaryRoundTrip() {
        // A zigzag, so simplification keeps every point.
        val pts = listOf(100.0, null, 120.0, 90.0).mapIndexed { i, e -> GpxPoint(45.0 + i * 0.01, 6.0 + (i % 2) * 0.01, e) }
        val p = TrackProfile.from(GpxDocument("z", listOf(pts), emptyList()))
        assertEquals(4, p.size)
        val bytes = ByteArrayOutputStream().also { p.write(it) }.toByteArray()
        val back = assertNotNull(TrackProfile.read(ByteArrayInputStream(bytes)))
        assertEquals(p.size, back.size)
        assertTrue(back.ele[1].isNaN())
        assertEquals(p.gainM, back.gainM)
        assertEquals(null, TrackProfile.read(ByteArrayInputStream(byteArrayOf(1, 2, 3))))
    }

    @Test
    fun largeFileStaysFast() {
        val n = 50_000
        val big = GpxDocument("big", listOf(List(n) {
            GpxPoint(45.0 + kotlin.math.sin(it / 300.0) * 0.05, 6.0 + it * 0.00002, 1000.0 + it % 37)
        }), emptyList())
        val start = System.nanoTime()
        val p = TrackProfile.from(big)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue(p.size < n / 5, "simplified to ${p.size} points")
        assertTrue(ms < 3_000, "took $ms ms")
    }
}
