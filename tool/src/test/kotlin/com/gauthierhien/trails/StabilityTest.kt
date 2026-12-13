package com.gauthierhien.trails

import com.gauthierhien.trails.follow.Snapper
import com.gauthierhien.trails.gpx.GpxParser
import com.gauthierhien.trails.mvt.MvtTile
import com.gauthierhien.trails.track.TrackProfile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.system.measureTimeMillis
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Large and broken inputs: nothing may hang, crash or blow up memory. */
class StabilityTest {
    /** A 50,000-point recording: a wandering 250 km line, a point every 5 m with GPS noise. */
    private fun giantGpx(n: Int = 50_000): String {
        val r = Random(1)
        val sb = StringBuilder(n * 90)
        sb.append("""<?xml version="1.0"?><gpx version="1.1" creator="test"><trk><name>Giant</name><trkseg>""")
        var lat = 45.0; var lon = 6.0; var heading = 0.0; var ele = 1000.0
        for (i in 0 until n) {
            heading += r.nextDouble(-0.2, 0.2)
            lat += cos(heading) * 5 / 111_195 + r.nextDouble(-2e-5, 2e-5)
            lon += sin(heading) * 5 / 78_600 + r.nextDouble(-2e-5, 2e-5)
            ele += r.nextDouble(-1.0, 1.1)
            sb.append("""<trkpt lat="%.7f" lon="%.7f"><ele>%.1f</ele><time>2026-06-01T08:%02d:%02dZ</time></trkpt>""".format(java.util.Locale.US, lat, lon, ele, (i / 60) % 60, i % 60))
        }
        sb.append("</trkseg></trk></gpx>")
        return sb.toString()
    }

    @Test
    fun `a 50k point file parses, simplifies and snaps quickly`() {
        val text = giantGpx()
        lateinit var profile: TrackProfile
        val parseMs = measureTimeMillis { profile = TrackProfile.from(GpxParser.parse(text)) }
        println("50k points: parsed and profiled in $parseMs ms, kept ${profile.size} points, ${profile.distanceM / 1000} km")
        assertTrue(parseMs < 5_000, "parse took $parseMs ms")
        assertTrue(profile.size < 50_000)

        // Cache round trip.
        val out = ByteArrayOutputStream()
        profile.write(out)
        val back = TrackProfile.read(ByteArrayInputStream(out.toByteArray()))!!
        assertTrue(back.size == profile.size)

        // Walking the whole track: each fix searches a window, not the whole file.
        val s = Snapper(profile, reversed = false)
        val snapMs = measureTimeMillis {
            var i = 0
            while (i < profile.size) { s.snap(profile.lat[i], profile.lon[i]); i += 10 }
        }
        val fixes = profile.size / 10
        println("$fixes fixes snapped in $snapMs ms")
        assertTrue(snapMs.toDouble() / fixes < 5.0, "${snapMs.toDouble() / fixes} ms per fix")
        // It never lost the walker on the way, so the last point is found at the end.
        s.snap(profile.lat.last(), profile.lon.last())
        assertTrue(s.lastAlongM!! > profile.distanceM - 1, "ended at ${s.lastAlongM} of ${profile.distanceM}")
    }

    @Test
    fun `broken tile bytes throw instead of hanging`() {
        val r = Random(7)
        repeat(200) {
            val bytes = ByteArray(r.nextInt(1, 4000)).also(r::nextBytes)
            runCatching { MvtTile.decode(bytes) }
        }
        val good = File("src/test/resources/tiles/omt-14-8505-5830.pbf.gz").readBytes()
        for (cut in listOf(10, good.size / 3, good.size / 2, good.size - 5)) {
            runCatching { MvtTile.decode(good.copyOf(cut)) }
        }
        // Flipped bytes in a valid tile.
        repeat(100) {
            val b = good.copyOf()
            repeat(5) { b[r.nextInt(20, b.size)] = r.nextInt(256).toByte() }
            runCatching { MvtTile.decode(b) }
        }
    }

    @Test
    fun `a corrupt track cache is ignored, not trusted`() {
        val r = Random(3)
        repeat(200) {
            val b = ByteArray(r.nextInt(0, 500)).also(r::nextBytes)
            runCatching { TrackProfile.read(ByteArrayInputStream(b)) }.getOrNull()
        }
        // A cache cut in the middle reads as null.
        val p = TrackProfile.from(GpxParser.parse(giantGpx(2_000)))
        val out = ByteArrayOutputStream(); p.write(out)
        assertNull(TrackProfile.read(ByteArrayInputStream(out.toByteArray().copyOf(out.size() / 2))))
    }
}
