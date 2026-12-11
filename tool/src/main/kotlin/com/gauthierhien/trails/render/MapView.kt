package com.gauthierhien.trails.render

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import android.graphics.RectF
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.gauthierhien.trails.track.TrackProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A track projected once to world units, for drawing on top of the map, in the walked direction. */
class TrackOverlay(profile: TrackProfile, val reversed: Boolean = false) {
    val x = DoubleArray(profile.size) { Mercator.x(profile.lon[it]) }
    val y = DoubleArray(profile.size) { Mercator.y(profile.lat[it]) }
    val minX = x.min(); val maxX = x.max()
    val minY = y.min(); val maxY = y.max()

    /** Length from the first point, in world units. */
    val along = DoubleArray(x.size).also { a ->
        for (i in 1 until x.size) {
            val dx = x[i] - x[i - 1]; val dy = y[i] - y[i - 1]
            a[i] = a[i - 1] + sqrt(dx * dx + dy * dy)
        }
    }
    val length get() = along.last()

    /** GPX waypoints, in world units. */
    val waypoints = profile.waypoints.map { Triple(Mercator.x(it.lon), Mercator.y(it.lat), it.name?.trim()?.takeIf(String::isNotEmpty)) }

    /** Point and heading (radians, screen axes) at world length [d] from the first point. */
    fun at(d: Double): Triple<Double, Double, Double> {
        var lo = 0
        var hi = along.size - 1
        while (hi - lo > 1) { val m = (lo + hi) ushr 1; if (along[m] <= d) lo = m else hi = m }
        val seg = along[hi] - along[lo]
        val t = if (seg > 0) ((d - along[lo]) / seg).coerceIn(0.0, 1.0) else 0.0
        return Triple(
            x[lo] + (x[hi] - x[lo]) * t,
            y[lo] + (y[hi] - y[lo]) * t,
            atan2(y[hi] - y[lo], x[hi] - x[lo]),
        )
    }
}

/**
 * Where the map looks: centre in world units and a fractional zoom. Tiles are drawn at the
 * nearest whole zoom and scaled to the exact one, so pinching stops wherever the fingers do.
 */
class MapViewState {
    var centerX by mutableDoubleStateOf(0.5)
    var centerY by mutableDoubleStateOf(0.5)
    var zoom by mutableDoubleStateOf(Mercator.MIN_ZOOM.toDouble())
    var framed by mutableStateOf(false)

    fun frame(t: TrackOverlay, widthPx: Float, heightPx: Float) {
        centerX = (t.minX + t.maxX) / 2
        centerY = (t.minY + t.maxY) / 2
        zoom = Mercator.fitZoom(t.minX, t.minY, t.maxX, t.maxY, widthPx * 0.85f, heightPx * 0.85f)
        framed = true
    }

    /** Pinch by [factor] keeping the world point under [focus] (screen px from the top left) in place. */
    fun zoomAround(factor: Float, focus: Offset, width: Int, height: Int) {
        val s = Mercator.worldPx(zoom)
        val wx = centerX + (focus.x - width / 2.0) / s
        val wy = centerY + (focus.y - height / 2.0) / s
        zoom = (zoom + log2(factor.toDouble())).coerceIn(Mercator.MIN_ZOOM.toDouble(), Mercator.MAX_ZOOM.toDouble())
        val s2 = Mercator.worldPx(zoom)
        centerX = (wx - (focus.x - width / 2.0) / s2).coerceIn(0.0, 1.0)
        centerY = (wy - (focus.y - height / 2.0) / s2).coerceIn(0.0, 1.0)
    }

    fun panBy(dx: Float, dy: Float) {
        val s = Mercator.worldPx(zoom)
        centerX = (centerX - dx / s).coerceIn(0.0, 1.0)
        centerY = (centerY - dy / s).coerceIn(0.0, 1.0)
    }
}

/** The walker's position in world units; [usable] false for an old or rough fix, drawn hollow. */
data class MapMarker(val x: Double, val y: Double, val usable: Boolean)

@Composable
fun MapView(
    state: MapViewState,
    cache: TileCache?,
    track: TrackOverlay?,
    modifier: Modifier = Modifier,
    marker: MapMarker? = null,
    /** Pinch zooms around the view's centre (Follow keeps the position there) instead of the fingers. */
    zoomAroundCenter: Boolean = false,
    /** Called when the user drags the map with one finger (Follow then stops following the position). */
    onUserMove: () -> Unit = {},
) {
    val version by (cache?.version ?: noTiles).collectAsState()
    val bg = Color(cache?.style?.background ?: android.graphics.Color.BLACK)
    val trackColor = Color(cache?.style?.track ?: android.graphics.Color.WHITE)
    val casingColor = Color(cache?.style?.trackCasing ?: android.graphics.Color.BLACK)

    Canvas(
        modifier.clipToBounds().pointerInput(state) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val event = awaitPointerEvent()
                    val pan = event.calculatePan()
                    val factor = event.calculateZoom()
                    val pinching = event.changes.count { it.pressed } > 1
                    if (pan != Offset.Zero && !(pinching && zoomAroundCenter)) {
                        state.panBy(pan.x, pan.y)
                        if (!pinching) onUserMove()
                    }
                    if (factor != 1f) {
                        val focus = if (zoomAroundCenter) Offset(size.width / 2f, size.height / 2f) else event.calculateCentroid()
                        state.zoomAround(factor, focus, size.width, size.height)
                    }
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                } while (event.changes.any { it.pressed })
            }
        },
    ) {
        if (track != null && !state.framed) state.frame(track, size.width, size.height)
        drawRect(bg)
        @Suppress("UNUSED_EXPRESSION") version // redraw when tiles arrive

        val zoom = state.zoom
        val tz = Mercator.tileZoom(zoom)
        val s = Mercator.worldPx(zoom)
        val cx = state.centerX
        val cy = state.centerY
        fun sx(wx: Double) = ((wx - cx) * s + size.width / 2).toFloat()
        fun sy(wy: Double) = ((wy - cy) * s + size.height / 2).toFloat()

        val hasTiles = cache != null && Mercator.dataZoom(tz) >= 0
        if (hasTiles) drawTiles(cache!!, tz, s, ::sx, ::sy)

        if (track != null) {
            val w = if (tz >= 14) 14f else 12f
            val path = Path()
            var lastX = Float.NaN
            var lastY = Float.NaN
            for (i in track.x.indices) {
                val px = sx(track.x[i])
                val py = sy(track.y[i])
                if (i == 0) path.moveTo(px, py)
                else if (i == track.x.size - 1 || abs(px - lastX) + abs(py - lastY) >= 2f) path.lineTo(px, py) else continue
                lastX = px; lastY = py
            }
            drawPath(path, casingColor, style = Stroke(w + 6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path, trackColor, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawDirection(track, zoom, s, ::sx, ::sy, trackColor, casingColor)
            // Start, where the user begins walking: a ring.
            val s0 = if (track.reversed) track.x.size - 1 else 0
            drawCircle(casingColor, 16f, Offset(sx(track.x[s0]), sy(track.y[s0])))
            drawCircle(trackColor, 11f, Offset(sx(track.x[s0]), sy(track.y[s0])), style = Stroke(6f))
            // Waypoints: small diamonds, over the track.
            track.waypoints.forEach { (wx, wy, _) ->
                val p = Offset(sx(wx), sy(wy))
                if (p.x !in -20f..size.width + 20f || p.y !in -20f..size.height + 20f) return@forEach
                drawPath(diamond(p, 15f), casingColor)
                drawPath(diamond(p, 10f), trackColor)
            }
        }

        // Labels over the track, with a halo, so names along it stay readable.
        // The attribution line along the bottom left is kept clear.
        val placed = arrayListOf(RectF(0f, size.height - ATTRIBUTION_STRIP_PX, size.width * 0.85f, size.height))
        // Waypoint names first: they're the walker's own, so they win over the map's.
        if (track != null && zoom >= WAYPOINT_NAMES_ZOOM) {
            track.waypoints.forEach { (wx, wy, name) ->
                if (name != null) place(placed, name, sx(wx), sy(wy) - 30f, 24f, false, cache?.style)
            }
        }
        if (hasTiles) drawLabels(cache!!, tz, ::sx, ::sy, placed)

        if (marker != null) {
            val p = Offset(sx(marker.x), sy(marker.y))
            drawCircle(casingColor, 26f, p)
            if (marker.usable) {
                drawCircle(trackColor, 20f, p)
            } else {
                drawCircle(trackColor, 17f, p, style = Stroke(6f))
            }
        }
    }
}

/**
 * Tiles of whole zoom [tz], scaled to the current zoom. A tile not drawn yet is stood in for by
 * its parent or its children when they're in memory, so crossing a zoom level shows no holes.
 */
private fun DrawScope.drawTiles(cache: TileCache, tz: Int, s: Double, sx: (Double) -> Float, sy: (Double) -> Float) {
    val n = 1 shl tz
    // World x of the screen's left edge is -sx(0) / s, and so on.
    val x0 = floor(-sx(0.0) / s * n).toInt().coerceAtLeast(0)
    val y0 = floor(-sy(0.0) / s * n).toInt().coerceAtLeast(0)
    val x1 = floor((size.width - sx(0.0)) / s * n).toInt().coerceAtMost(n - 1)
    val y1 = floor((size.height - sy(0.0)) / s * n).toInt().coerceAtMost(n - 1)
    for (ty in y0..y1) for (tx in x0..x1) {
        // Edges from world coordinates, rounded, so neighbours meet with no seam.
        val l = sx(tx.toDouble() / n).roundToInt()
        val t = sy(ty.toDouble() / n).roundToInt()
        val r = sx((tx + 1).toDouble() / n).roundToInt()
        val b = sy((ty + 1).toDouble() / n).roundToInt()
        val bmp = cache.get(tz, tx, ty)
        if (bmp != null) { blit(bmp, 0, 0, bmp.width, l, t, r, b); continue }
        // Parent: the quarter of it covering this tile.
        val parent = cache.peek(tz - 1, tx shr 1, ty shr 1)
        if (parent != null) {
            val half = parent.width / 2
            blit(parent, (tx and 1) * half, (ty and 1) * half, half, l, t, r, b)
        } else {
            // Children: each in its quarter.
            val mx = (l + r) / 2; val my = (t + b) / 2
            for (dy in 0..1) for (dx in 0..1) {
                val c = cache.peek(tz + 1, tx * 2 + dx, ty * 2 + dy) ?: continue
                blit(c, 0, 0, c.width, if (dx == 0) l else mx, if (dy == 0) t else my, if (dx == 0) mx else r, if (dy == 0) my else b)
            }
        }
    }
}

private fun diamond(c: Offset, r: Float) = Path().apply {
    moveTo(c.x, c.y - r); lineTo(c.x + r, c.y); lineTo(c.x, c.y + r); lineTo(c.x - r, c.y); close()
}

/**
 * Place names and peaks of the visible tiles, placed over the whole view in priority order:
 * a label that would overlap one already placed, or cross the view's edge, is left out.
 */
private fun DrawScope.drawLabels(
    cache: TileCache, tz: Int, sx: (Double) -> Float, sy: (Double) -> Float, placed: ArrayList<RectF>,
) {
    val n = 1 shl tz
    val s = (sx(1.0) - sx(0.0)).toDouble()
    val x0 = floor(-sx(0.0) / s * n).toInt().coerceAtLeast(0)
    val y0 = floor(-sy(0.0) / s * n).toInt().coerceAtLeast(0)
    val x1 = floor((size.width - sx(0.0)) / s * n).toInt().coerceAtMost(n - 1)
    val y1 = floor((size.height - sy(0.0)) / s * n).toInt().coerceAtMost(n - 1)
    val labels = ArrayList<MapLabel>()
    for (ty in y0..y1) for (tx in x0..x1) labels.addAll(cache.labels(tz, tx, ty))
    labels.sortWith(compareBy({ it.priority }, { it.wy }, { it.wx }))
    for (l in labels) place(placed, l.text, sx(l.wx), sy(l.wy) + l.dyPx, l.sizePx, l.bold, cache.style)
}

/** Draws [text] centred on (x, y) if it fits the view and clears every box in [placed]. */
private fun DrawScope.place(
    placed: ArrayList<RectF>, text: String, x: Float, y: Float, size: Float, bold: Boolean, style: MapStyle?,
) {
    val st = style ?: return
    val fill = st.text(size, bold)
    val w = fill.measureText(text)
    val box = RectF(x - w / 2 - 6, y - size, x + w / 2 + 6, y + size * 0.35f)
    if (box.left < 0 || box.top < 0 || box.right > this.size.width || box.bottom > this.size.height) return
    if (placed.any { RectF.intersects(it, box) }) return
    placed.add(box)
    drawIntoCanvas { c ->
        c.nativeCanvas.drawText(text, x, y, st.text(size, bold, halo = true))
        c.nativeCanvas.drawText(text, x, y, fill)
    }
}

private const val WAYPOINT_NAMES_ZOOM = 13.0
private const val ATTRIBUTION_STRIP_PX = 44f

private fun DrawScope.blit(bmp: Bitmap, sx: Int, sy: Int, side: Int, l: Int, t: Int, r: Int, b: Int) {
    drawImage(
        bmp.asImageBitmap(),
        srcOffset = IntOffset(sx, sy),
        srcSize = IntSize(side, side),
        dstOffset = IntOffset(l, t),
        dstSize = IntSize(r - l, b - t),
    )
}

/**
 * Chevrons pointing the way the track is walked (loops need it most). They sit at fixed
 * distances along the track, so they move with the map while zooming; the spacing halves or
 * doubles with each whole zoom level, which only adds or drops every other one. Chevrons on
 * tight bends, or too close to one already drawn, are skipped.
 */
private fun DrawScope.drawDirection(
    track: TrackOverlay, zoom: Double, s: Double, sx: (Double) -> Float, sy: (Double) -> Float,
    color: Color, casing: Color,
) {
    if (track.x.size < 2) return
    val spacing = CHEVRON_SPACING_PX / Mercator.worldPx(floor(zoom))
    val half = CHEVRON_HALF_PX
    val probe = half * 3 / s // world length either side used to test the bend
    val drawn = ArrayList<Offset>()
    var k = 1
    while (k * spacing < track.length - spacing / 2) {
        val walked = k++ * spacing
        val d = if (track.reversed) track.length - walked else walked
        val (wx, wy, _) = track.at(d)
        val p = Offset(sx(wx), sy(wy))
        if (p.x !in -half..size.width + half || p.y !in -half..size.height + half) continue
        if (drawn.any { (it - p).getDistanceSquared() < (half * 4).pow(2) }) continue
        val (ax, ay, _) = track.at(d - probe)
        val (bx, by, _) = track.at(d + probe)
        val h1 = atan2(wy - ay, wx - ax)
        val h2 = atan2(by - wy, bx - wx)
        var bend = abs(h2 - h1)
        if (bend > Math.PI) bend = 2 * Math.PI - bend
        if (bend > Math.toRadians(35.0)) continue
        var heading = atan2(by - ay, bx - ax)
        if (track.reversed) heading += Math.PI
        val ux = kotlin.math.cos(heading).toFloat(); val uy = kotlin.math.sin(heading).toFloat()
        val tip = Offset(p.x + ux * half, p.y + uy * half)
        val l = Offset(p.x - ux * half - uy * half, p.y - uy * half + ux * half)
        val r = Offset(p.x - ux * half + uy * half, p.y - uy * half - ux * half)
        val chevron = Path().apply { moveTo(l.x, l.y); lineTo(tip.x, tip.y); lineTo(r.x, r.y) }
        drawPath(chevron, casing, style = Stroke(CHEVRON_STROKE_PX + 6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(chevron, color, style = Stroke(CHEVRON_STROKE_PX, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawn.add(p)
    }
}

private const val CHEVRON_SPACING_PX = 240.0
private const val CHEVRON_HALF_PX = 10f
private const val CHEVRON_STROKE_PX = 5f

private val noTiles = MutableStateFlow(0)
