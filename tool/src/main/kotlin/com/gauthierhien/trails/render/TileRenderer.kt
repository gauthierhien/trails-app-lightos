package com.gauthierhien.trails.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.LruCache
import com.gauthierhien.trails.corridor.TileKey
import com.gauthierhien.trails.corridor.TileStorage
import com.gauthierhien.trails.dem.DemGrid
import com.gauthierhien.trails.dem.DemSource
import com.gauthierhien.trails.mvt.MvtFeature
import com.gauthierhien.trails.mvt.MvtTile

/**
 * A name to draw over the map, at world position ([wx], [wy]) plus [dyPx] screen pixels.
 * Labels are placed over the whole view, not per tile, so they're never cut at tile edges;
 * lower [priority] is placed first and wins collisions.
 */
class MapLabel(
    val text: String, val wx: Double, val wy: Double, val dyPx: Float,
    val sizePx: Float, val bold: Boolean, val priority: Int,
)

class RenderedTile(val bitmap: Bitmap, val labels: List<MapLabel>)

/**
 * Draws one display tile (512 px) from the downloaded vector tiles. A display tile above the data
 * zoom is a magnified part of its data tile (z14 shown at z17 is 1/8 of it).
 */
class TileRenderer(private val storage: TileStorage, val style: MapStyle, private val dem: DemSource? = null) {
    private val decoded = LruCache<TileKey, MvtTile>(6)

    /** Null when there's no data for this tile (not downloaded, or below the map zooms). */
    fun render(z: Int, x: Int, y: Int): RenderedTile? {
        val dz = Mercator.dataZoom(z)
        if (dz < 0) return null
        val shift = z - dz
        val key = TileKey(TileKey.Kind.Vector, dz, x shr shift, y shr shift)
        val tile = decoded.get(key) ?: run {
            val bytes = storage.read(key) ?: return null
            val tile = runCatching { MvtTile.decode(bytes) }.getOrNull()
            if (tile == null) {
                // Damaged on disk: forget it, so the map shows as incomplete and can be fixed.
                storage.delete(key)
                return null
            }
            tile.also { decoded.put(key, it) }
        }
        val px = Mercator.TILE_PX
        val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(style.background)
        val scale = 1 shl shift
        val subX = x - (key.x shl shift)
        val subY = y - (key.y shl shift)
        // Clip the canvas, not the geometry: clipped water polygons would outline the tile edge.
        canvas.clipRect(0f, 0f, px.toFloat(), px.toFloat())
        drawContours(canvas, z, x, y)
        val drawing = Drawing(canvas, tile, z, x, y, scale, subX, subY)
        drawing.draw()
        return RenderedTile(bitmap, drawing.labels)
    }

    /**
     * Contour lines from the z12 relief: every 100 m at z12, 50 m at z13, 20 m from z14, with
     * every 100 m line stronger. None below z12, where they'd be a grey mesh.
     */
    private fun drawContours(canvas: Canvas, z: Int, x: Int, y: Int) {
        val dem = dem ?: return
        if (z < DemGrid.ZOOM) return
        val interval = when (z) { 12 -> 100; 13 -> 50; else -> 20 }
        val shift = z - DemGrid.ZOOM
        val dx = x shr shift; val dy = y shr shift
        val lines = dem.contours(dx, dy, interval) ?: return
        val px = Mercator.TILE_PX.toFloat()
        // Grid cell g is relief pixel g - 1, whose centre is at (g - 0.5) / 256 of the relief tile.
        val k = px * (1 shl shift) / DemGrid.SIZE
        val ox = (x - (dx shl shift)) * px + 0.5f * k
        val oy = (y - (dy shl shift)) * px + 0.5f * k
        // This display tile, in grid cells, with a margin for line width.
        val gx0 = (ox - 4) / k; val gy0 = (oy - 4) / k
        val gx1 = (ox + px + 4) / k; val gy1 = (oy + px + 4) / k
        val minor = style.line(style.contour, if (z >= 15) 2f else 1.5f)
        val major = style.line(style.contourIndex, if (z >= 15) 3.5f else 2.5f)
        for (c in lines) {
            if (c.maxX < gx0 || c.minX > gx1 || c.maxY < gy0 || c.minY > gy1) continue
            val p = c.points
            val path = Path()
            path.moveTo(p[0] * k - ox, p[1] * k - oy)
            var i = 2
            while (i + 1 < p.size) { path.lineTo(p[i] * k - ox, p[i + 1] * k - oy); i += 2 }
            canvas.drawPath(path, if (c.level % 100 == 0) major else minor)
        }
    }

    private inner class Drawing(
        val canvas: Canvas, val tile: MvtTile, val z: Int, val x: Int, val y: Int,
        val scale: Int, val subX: Int, val subY: Int,
    ) {
        private val px = Mercator.TILE_PX.toFloat()
        val labels = ArrayList<MapLabel>()
        /** Line widths grow with the display zoom; z14 is the reference. */
        private val zf = when {
            z <= 10 -> 0.5f
            z <= 12 -> 0.7f
            z == 13 -> 0.85f
            z == 14 -> 1f
            z == 15 -> 1.4f
            z == 16 -> 2f
            else -> 2.8f
        }

        private fun k(extent: Int) = px * scale / extent

        private fun path(f: MvtFeature, extent: Int, close: Boolean): Path {
            val k = k(extent)
            val ox = subX * px
            val oy = subY * px
            val p = Path()
            for (part in f.parts) {
                p.moveTo(part[0] * k - ox, part[1] * k - oy)
                var i = 2
                while (i + 1 < part.size) { p.lineTo(part[i] * k - ox, part[i + 1] * k - oy); i += 2 }
                if (close) p.close()
            }
            if (close) p.fillType = Path.FillType.EVEN_ODD
            return p
        }

        fun draw() {
            tile["water"]?.let { l -> val paint = style.fill(style.water); l.features.forEach { canvas.drawPath(path(it, l.extent, true), paint) } }
            if (z >= 15) tile["building"]?.let { l -> val paint = style.fill(style.building); l.features.forEach { canvas.drawPath(path(it, l.extent, true), paint) } }
            tile["waterway"]?.let { l ->
                l.features.forEach {
                    val w = if (it.string("class") == "river") 4f else 2f
                    canvas.drawPath(path(it, l.extent, false), style.line(style.waterLine, w * zf))
                }
            }
            tile["transportation"]?.let { l ->
                // Minor roads first so major ones are drawn over them.
                l.features.filter { it.string("brunnel") != "tunnel" }
                    .sortedBy { roadRank(it.string("class")) }
                    .forEach { f -> roadPaint(f.string("class"))?.let { canvas.drawPath(path(f, l.extent, false), it) } }
            }
            drawPeaks()
            drawPlaces()
        }

        private fun roadRank(c: String?) = when (c) {
            "path", "track" -> 1
            "service", "minor" -> 2
            "tertiary" -> 3
            "secondary" -> 4
            "primary" -> 5
            "trunk", "motorway" -> 6
            else -> 0
        }

        private fun roadPaint(c: String?): Paint? = when (c) {
            "motorway", "trunk" -> style.line(style.majorRoad, 12f * zf)
            "primary" -> style.line(style.majorRoad, 10f * zf)
            "secondary", "tertiary" -> style.line(style.road, 8f * zf)
            "minor" -> style.line(style.minorRoad, 6f * zf)
            "service" -> style.line(style.minorRoad, 4f * zf)
            "track" -> style.line(style.trail, 3f * zf, floatArrayOf(12f * zf, 6f * zf))
            "path" -> style.line(style.trail, 3f * zf, floatArrayOf(4f * zf, 5f * zf))
            "rail" -> if (z >= 11) style.line(style.rail, 2f * zf, floatArrayOf(10f, 6f)) else null
            else -> null
        }

        /** Point features inside this display tile, in tile pixels. */
        private inline fun points(layer: String, block: (MvtFeature, Float, Float) -> Unit) {
            val l = tile[layer] ?: return
            val k = k(l.extent)
            for (f in l.features) {
                if (f.type != MvtFeature.Type.Point) continue
                val p = f.parts.firstOrNull() ?: continue
                val x = p[0] * k - subX * px
                val y = p[1] * k - subY * px
                if (x in 0f..px && y in 0f..px) block(f, x, y)
            }
        }

        private fun drawPlaces() {
            val minRank = when {
                z >= 13 -> 4
                z >= 11 -> 3
                z >= 9 -> 2
                else -> 1
            }
            val places = ArrayList<Triple<MvtFeature, Float, Float>>()
            points("place") { f, x, y -> places.add(Triple(f, x, y)) }
            places.sortBy { placeRank(it.first.string("class")) }
            for ((f, x, y) in places) {
                val rank = placeRank(f.string("class"))
                if (rank > minRank) continue
                val name = f.string("name") ?: continue
                label(name, x, y, 0f, size = if (rank <= 2) 30f else 26f, bold = rank <= 1, priority = rank)
            }
        }

        private fun placeRank(c: String?) = when (c) {
            "city" -> 1
            "town" -> 2
            "village" -> 3
            "hamlet", "suburb", "neighbourhood", "isolated_dwelling" -> 4
            else -> 9
        }

        private fun drawPeaks() {
            if (z < 12) return
            val fill = style.fill(style.label)
            points("mountain_peak") { f, x, y ->
                if (f.string("class") != "peak") return@points
                val s = 9f
                val tri = Path().apply { moveTo(x, y - s); lineTo(x + s, y + s * 0.7f); lineTo(x - s, y + s * 0.7f); close() }
                canvas.drawPath(tri, fill)
                val name = f.string("name")
                val ele = f.number("ele")?.toInt()
                val text = listOfNotNull(name, ele?.let { "$it m" }).joinToString(" ")
                if (text.isNotEmpty()) label(text, x, y, 34f, size = 24f, bold = false, priority = 5)
            }
        }

        private fun label(text: String, tx: Float, ty: Float, dy: Float, size: Float, bold: Boolean, priority: Int) {
            val n = (1 shl z).toDouble()
            labels.add(MapLabel(text, (x + tx / px) / n, (y + ty / px) / n, dy, size, bold, priority))
        }
    }
}
