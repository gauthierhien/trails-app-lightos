package com.gauthierhien.trails.dem

import kotlin.math.ceil
import kotlin.math.floor

/** One contour line at [level] metres; [points] are x0,y0,x1,y1… in grid cells. */
class Contour(val level: Int, val points: FloatArray) {
    val minX: Float; val minY: Float; val maxX: Float; val maxY: Float
    init {
        var a = Float.MAX_VALUE; var b = Float.MAX_VALUE; var c = -Float.MAX_VALUE; var d = -Float.MAX_VALUE
        var i = 0
        while (i + 1 < points.size) {
            a = minOf(a, points[i]); c = maxOf(c, points[i]); b = minOf(b, points[i + 1]); d = maxOf(d, points[i + 1]); i += 2
        }
        minX = a; minY = b; maxX = c; maxY = d
    }
}

/** Contour lines from an elevation grid: 3x3 smoothing, marching squares, segments chained into lines. */
object Contours {
    fun of(grid: DemGrid, interval: Int): List<Contour> =
        trace(smooth(grid.values, DemGrid.STRIDE, DemGrid.STRIDE), DemGrid.STRIDE, DemGrid.STRIDE, interval)

    /**
     * Contours of a relief tile given with a 2-pixel border ([Terrarium.values]): smoothed with
     * real neighbour pixels, then traced on the usual 1-pixel-border grid, so lines meet exactly
     * at tile edges. Clamped smoothing at the edge shifted lines by up to a contour on steep slopes.
     */
    fun ofWide(wide: FloatArray, interval: Int): List<Contour> {
        val w = DemGrid.STRIDE + 2
        require(wide.size == w * w)
        val smoothed = smooth(wide, w, w)
        val s = DemGrid.STRIDE
        val inner = FloatArray(s * s) { smoothed[(it / s + 1) * w + it % s + 1] }
        return trace(inner, s, s, interval)
    }

    /** 3x3 box blur, edges clamped: takes the 30 m model's stair steps out of the lines. */
    fun smooth(v: FloatArray, w: Int, h: Int): FloatArray {
        val out = FloatArray(v.size)
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0f
            for (dy in -1..1) for (dx in -1..1) {
                sum += v[(y + dy).coerceIn(0, h - 1) * w + (x + dx).coerceIn(0, w - 1)]
            }
            out[y * w + x] = sum / 9f
        }
        return out
    }

    fun trace(v: FloatArray, w: Int, h: Int, interval: Int): List<Contour> {
        var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
        for (e in v) { if (e < lo) lo = e; if (e > hi) hi = e }
        if (lo > hi) return emptyList()
        val out = ArrayList<Contour>()
        var level = ceil(lo / interval).toInt() * interval
        while (level <= floor(hi)) {
            traceLevel(v, w, h, level.toFloat()).forEach { out.add(Contour(level, it)) }
            level += interval
        }
        return out
    }

    /**
     * Edges are numbered: horizontal edge from cell corner (i, j) to (i+1, j) is (j*w+i)*2,
     * vertical edge from (i, j) to (i, j+1) is (j*w+i)*2+1. Each crossed edge is shared by at most
     * two cells, so every crossing joins at most two segments and lines chain without ambiguity.
     */
    private fun traceLevel(v: FloatArray, w: Int, h: Int, level: Float): List<FloatArray> {
        val point = HashMap<Int, Long>()      // edge -> packed (x, y)
        val links = HashMap<Int, IntArray>()  // edge -> up to two linked edges (-1 when none)

        fun cross(edge: Int): Int {
            if (edge !in point) {
                val corner = edge ushr 1
                val i = corner % w; val j = corner / w
                val a = v[j * w + i]
                val (x, y) = if (edge and 1 == 0) {
                    val b = v[j * w + i + 1]
                    (i + (level - a) / (b - a)) to j.toFloat()
                } else {
                    val b = v[(j + 1) * w + i]
                    i.toFloat() to (j + (level - a) / (b - a))
                }
                point[edge] = (java.lang.Float.floatToRawIntBits(x).toLong() shl 32) or
                    (java.lang.Float.floatToRawIntBits(y).toLong() and 0xffffffffL)
            }
            return edge
        }
        fun link(e1: Int, e2: Int) {
            for ((a, b) in listOf(e1 to e2, e2 to e1)) {
                val l = links.getOrPut(a) { intArrayOf(-1, -1) }
                if (l[0] == -1) l[0] = b else l[1] = b
            }
        }

        for (j in 0 until h - 1) for (i in 0 until w - 1) {
            val a = v[j * w + i]; val b = v[j * w + i + 1]
            val c = v[(j + 1) * w + i + 1]; val d = v[(j + 1) * w + i]
            val code = (if (a >= level) 8 else 0) or (if (b >= level) 4 else 0) or
                (if (c >= level) 2 else 0) or (if (d >= level) 1 else 0)
            if (code == 0 || code == 15) continue
            val top = (j * w + i) * 2
            val bottom = ((j + 1) * w + i) * 2
            val left = (j * w + i) * 2 + 1
            val right = (j * w + i + 1) * 2 + 1
            val high = (a + b + c + d) / 4 >= level
            when (code) {
                1, 14 -> link(cross(left), cross(bottom))
                2, 13 -> link(cross(bottom), cross(right))
                3, 12 -> link(cross(left), cross(right))
                4, 11 -> link(cross(top), cross(right))
                6, 9 -> link(cross(top), cross(bottom))
                7, 8 -> link(cross(top), cross(left))
                5 -> if (high) { link(cross(top), cross(left)); link(cross(bottom), cross(right)) }
                     else { link(cross(top), cross(right)); link(cross(left), cross(bottom)) }
                10 -> if (high) { link(cross(top), cross(right)); link(cross(left), cross(bottom)) }
                      else { link(cross(top), cross(left)); link(cross(bottom), cross(right)) }
            }
        }

        val lines = ArrayList<FloatArray>()
        val done = HashSet<Int>()
        fun xy(e: Int, out: FloatList) {
            val p = point[e]!!
            out.add(java.lang.Float.intBitsToFloat((p ushr 32).toInt()))
            out.add(java.lang.Float.intBitsToFloat(p.toInt()))
        }
        fun walk(start: Int): FloatArray {
            val out = FloatList()
            var prev = -1
            var cur = start
            while (cur != -1 && cur !in done) {
                done.add(cur)
                xy(cur, out)
                val l = links[cur]!!
                val next = if (l[0] != prev) l[0] else l[1]
                prev = cur
                cur = next
            }
            // Closed ring: repeat the first point.
            if (cur == start) xy(start, out)
            return out.toArray()
        }
        // Open lines first, from an end (an edge with one link); then closed rings.
        for ((e, l) in links) if (e !in done && l[1] == -1) lines.add(walk(e))
        for (e in links.keys) if (e !in done) lines.add(walk(e))
        return lines.filter { it.size >= 4 }
    }

    private class FloatList {
        private var a = FloatArray(32)
        private var n = 0
        fun add(f: Float) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = f }
        fun toArray() = a.copyOf(n)
    }
}
