package com.gauthierhien.trails

import com.gauthierhien.trails.dem.Contours
import com.gauthierhien.trails.dem.DemGrid
import com.gauthierhien.trails.dem.Terrarium
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReliefTest {
    private val n = DemGrid.SIZE
    private val s = DemGrid.STRIDE

    /** Terrarium pixel for [metres]. */
    private fun px(metres: Double): Int {
        val v = metres + 32768
        val r = (v / 256).toInt(); val g = (v - r * 256).toInt(); val b = ((v - r * 256 - g) * 256).toInt()
        return (0xff shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun tile(f: (Int, Int) -> Double) = IntArray(n * n) { px(f(it % n, it / n)) }

    @Test
    fun `terrarium decoding`() {
        assertEquals(0f, Terrarium.elevation(px(0.0)))
        assertEquals(1234.5f, Terrarium.elevation(px(1234.5)), 0.01f)
        assertEquals(-50f, Terrarium.elevation(px(-50.0)))
    }

    @Test
    fun `border comes from the neighbour, or repeats the edge`() {
        val g = Terrarium.grid(tile { x, _ -> x.toDouble() }) { dx, _ -> if (dx == 1) tile { x, _ -> 1000.0 + x } else null }
        assertEquals(0f, g[1, 10]); assertEquals(255f, g[n, 10])
        assertEquals(1000f, g[n + 1, 10]) // first column of the right neighbour
        assertEquals(0f, g[0, 10])        // no left neighbour: edge repeated
    }

    @Test
    fun `bilinear sampling on a slope`() {
        val g = Terrarium.grid(tile { x, y -> x * 2.0 + y }) { _, _ -> null }
        // Pixel (10, 20) centre.
        assertEquals(40f, g.sample(10.5 / n, 20.5 / n), 0.01f)
        assertEquals(41f, g.sample(11.0 / n, 20.5 / n), 0.01f)
    }

    @Test
    fun `a cone gives closed concentric rings`() {
        val v = FloatArray(s * s) { i ->
            val x = i % s - s / 2.0; val y = i / s - s / 2.0
            (1000 - hypot(x, y) * 5).toFloat()
        }
        val lines = Contours.trace(v, s, s, 100)
        // 1000 m at the top down to ~1000 - 128*5*√2 at the corners: rings at 900..500 fully inside.
        for (level in listOf(900, 800, 700, 600, 500)) {
            val ring = lines.single { it.level == level }
            val p = ring.points
            assertEquals(p[0], p[p.size - 2], 1e-4f); assertEquals(p[1], p[p.size - 1], 1e-4f)
            val radius = (1000 - level) / 5.0
            var i = 0
            while (i < p.size) {
                assertTrue(abs(hypot(p[i] - s / 2.0, p[i + 1] - s / 2.0) - radius) < 1.0)
                i += 2
            }
        }
    }

    @Test
    fun `a plane gives one straight open line per level`() {
        val v = FloatArray(s * s) { i -> (i % s) * 10f } // rises eastward, 10 m per cell
        val lines = Contours.trace(v, s, s, 100)
        assertEquals((1..25).map { it * 100 }, lines.map { it.level }.sorted())
        lines.forEach { c ->
            assertEquals(s * 2, c.points.size) // one point per row
            assertTrue(c.maxX - c.minX < 1e-3f)
        }
    }

    @Test
    fun `model elevation fills a track without any`() {
        val n = 101
        val flat = com.gauthierhien.trails.track.TrackProfile(
            lat = DoubleArray(n) { 45.0 + it * 0.001 }, lon = DoubleArray(n) { 6.0 },
            ele = FloatArray(n) { Float.NaN }, cumDistM = FloatArray(n) { it * 111f },
            cumGainM = FloatArray(n), cumLossM = FloatArray(n), waypoints = emptyList(),
        )
        assertTrue(!flat.hasElevation)
        // Up 500 m over the first half, back down 300 m, with 4 m of noise the hysteresis ignores.
        val filled = flat.withModelElevation { lat, _ ->
            val i = ((lat - 45.0) / 0.001).toInt()
            (1000 + (if (i <= 50) i * 10 else 500 - (i - 50) * 6) + (if (i % 2 == 0) 4 else 0)).toFloat()
        }!!
        assertTrue(filled.hasElevation)
        assertEquals(500f, filled.gainM, 15f)
        assertEquals(300f, filled.lossM, 15f)
        // A point outside the downloaded relief: nothing is estimated.
        assertEquals(null, flat.withModelElevation { lat, _ -> if (lat > 45.05) null else 1000f })
    }

    @Test
    fun `real tile around Lac Blanc`() {
        val pixels = decodePng(File("src/test/resources/tiles/dem-12-2126-1457.png").readBytes())
        val g = Terrarium.grid(pixels) { _, _ -> null }
        val all = g.values.drop(s).dropLast(s)
        // Chamonix valley ~1000 m up to the Aiguilles Rouges ~2900 m.
        assertTrue(all.min() in 900f..1300f, "min ${all.min()}")
        assertTrue(all.max() in 2700f..3200f, "max ${all.max()}")
        val lines = Contours.of(g, 100)
        assertTrue(lines.size in 20..2000, "${lines.size} lines")
        assertTrue(lines.all { it.level % 100 == 0 })
    }

    /** Minimal PNG reader for 8-bit RGB or RGBA, non-interlaced (what Terrarium tiles are). */
    private fun decodePng(bytes: ByteArray): IntArray {
        val buf = java.nio.ByteBuffer.wrap(bytes)
        buf.position(8)
        var w = 0; var h = 0; var channels = 3
        val idat = java.io.ByteArrayOutputStream()
        while (buf.hasRemaining()) {
            val len = buf.int
            val type = String(ByteArray(4).also { buf.get(it) }, Charsets.US_ASCII)
            val data = ByteArray(len).also { buf.get(it) }
            buf.int // crc
            when (type) {
                "IHDR" -> {
                    val d = java.nio.ByteBuffer.wrap(data); w = d.int; h = d.int
                    require(data[8].toInt() == 8 && data[12].toInt() == 0)
                    channels = when (data[9].toInt()) { 2 -> 3; 6 -> 4; else -> error("colour type ${data[9]}") }
                }
                "IDAT" -> idat.write(data)
                "IEND" -> break
            }
        }
        val raw = java.util.zip.InflaterInputStream(idat.toByteArray().inputStream()).readBytes()
        val stride = w * channels
        val prev = IntArray(stride); val cur = IntArray(stride)
        val out = IntArray(w * h)
        var pos = 0
        for (y in 0 until h) {
            val filter = raw[pos++].toInt()
            for (i in 0 until stride) {
                val x = raw[pos++].toInt() and 0xff
                val a = if (i >= channels) cur[i - channels] else 0
                val b = prev[i]
                val c = if (i >= channels) prev[i - channels] else 0
                cur[i] = (x + when (filter) {
                    0 -> 0; 1 -> a; 2 -> b; 3 -> (a + b) / 2
                    4 -> { val p = a + b - c; val pa = abs(p - a); val pb = abs(p - b); val pc = abs(p - c)
                        if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c }
                    else -> error("filter $filter")
                }) and 0xff
            }
            for (x in 0 until w) {
                val o = x * channels
                out[y * w + x] = (0xff shl 24) or (cur[o] shl 16) or (cur[o + 1] shl 8) or cur[o + 2]
            }
            cur.copyInto(prev)
        }
        return out
    }

    @Test
    fun `contours of neighbouring tiles meet at their shared edge`() {
        val n = DemGrid.SIZE
        // A bumpy surface spanning two tiles side by side, steep enough for lines every pixel.
        fun h(x: Int, y: Int) = 1500.0 + 40 * x + 300 * kotlin.math.sin(x / 7.0) * kotlin.math.cos(y / 11.0)
        fun tile(ox: Int) = IntArray(n * n) {
            val e = h(ox + it % n, it / n) + 32768
            val r = (e / 256).toInt(); val g = (e - r * 256).toInt(); val b = ((e - r * 256 - g) * 256).toInt()
            (0xff shl 24) or (r shl 16) or (g shl 8) or b
        }
        val a = tile(0); val b = tile(n)
        val la = com.gauthierhien.trails.dem.Contours.ofWide(Terrarium.values(a, { dx, dy -> if (dx == 1 && dy == 0) b else null }, 2), 20)
        val lb = com.gauthierhien.trails.dem.Contours.ofWide(Terrarium.values(b, { dx, dy -> if (dx == -1 && dy == 0) a else null }, 2), 20)
        // Crossings on A's grid column 257 (pixel 256) are B's column 1 (pixel 0).
        fun onColumn(lines: List<com.gauthierhien.trails.dem.Contour>, col: Float) = lines.flatMap { c ->
            (0 until c.points.size / 2).map { c.points[it * 2] to c.points[it * 2 + 1] }
                .filter { it.first == col && it.second in 6f..250f }.map { c.level to it.second }
        }.sortedWith(compareBy({ it.first }, { it.second }))
        val ea = onColumn(la, 257f); val eb = onColumn(lb, 1f)
        assertTrue(ea.size > 20)
        assertEquals(ea.size, eb.size)
        ea.zip(eb).forEach { (p, q) -> assertEquals(p.first, q.first); assertEquals(p.second, q.second, 1e-3f) }
    }
}
