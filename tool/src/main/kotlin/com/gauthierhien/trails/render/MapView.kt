package com.gauthierhien.trails.render

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import android.graphics.RectF
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import com.gauthierhien.trails.track.TrackProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.pow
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
 * Where the map looks: centre in world units, a fractional zoom, a bearing and a tilt (see
 * [Camera]). Tiles are drawn at the nearest whole zoom and scaled to the exact one, so pinching
 * stops wherever the fingers do.
 */
class MapViewState {
    var centerX by mutableDoubleStateOf(0.5)
    var centerY by mutableDoubleStateOf(0.5)
    var zoom by mutableDoubleStateOf(Mercator.MIN_ZOOM.toDouble())
    /** Radians clockwise from north: the direction at the top of the screen. */
    var bearing by mutableDoubleStateOf(0.0)
    /** Radians from straight down, 0 to [Camera.MAX_TILT]. */
    var tilt by mutableDoubleStateOf(0.0)
    var framed by mutableStateOf(false)

    val isNorthUp get() = abs(bearing) < 1e-3 && tilt < 1e-3

    fun camera(width: Float, height: Float) = Camera(centerX, centerY, zoom, bearing, tilt, width, height)

    fun frame(t: TrackOverlay, widthPx: Float, heightPx: Float) {
        centerX = (t.minX + t.maxX) / 2
        centerY = (t.minY + t.maxY) / 2
        zoom = Mercator.fitZoom(t.minX, t.minY, t.maxX, t.maxY, widthPx * 0.85f, heightPx * 0.85f)
        framed = true
    }

    fun northUp() { bearing = 0.0; tilt = 0.0 }

    /** Runs [change] keeping the world point under screen point [focus] where it is. */
    private inline fun keeping(focus: Offset, width: Int, height: Int, change: () -> Unit) {
        val before = camera(width.toFloat(), height.toFloat()).unproject(focus.x.toDouble(), focus.y.toDouble())
        change()
        val after = camera(width.toFloat(), height.toFloat()).unproject(focus.x.toDouble(), focus.y.toDouble())
        if (before != null && after != null) {
            centerX = (centerX + before[0] - after[0]).coerceIn(0.0, 1.0)
            centerY = (centerY + before[1] - after[1]).coerceIn(0.0, 1.0)
        }
    }

    /** Pinch by [factor] keeping the world point under [focus] (screen px from the top left) in place. */
    fun zoomAround(factor: Float, focus: Offset, width: Int, height: Int) = keeping(focus, width, height) {
        zoom = (zoom + log2(factor.toDouble())).coerceIn(Mercator.MIN_ZOOM.toDouble(), Mercator.MAX_ZOOM.toDouble())
    }

    /** Turns the map by [degrees] (clockwise on screen) around [focus]. */
    fun rotateAround(degrees: Float, focus: Offset, width: Int, height: Int) = keeping(focus, width, height) {
        var b = bearing - Math.toRadians(degrees.toDouble())
        while (b > Math.PI) b -= 2 * Math.PI
        while (b <= -Math.PI) b += 2 * Math.PI
        bearing = b
    }

    fun tiltBy(radians: Double) { tilt = (tilt + radians).coerceIn(0.0, Camera.MAX_TILT) }

    /** Drags the ground from screen point [from] to [to]. */
    fun panBy(from: Offset, to: Offset, width: Int, height: Int) {
        val cam = camera(width.toFloat(), height.toFloat())
        val a = cam.unproject(from.x.toDouble(), from.y.toDouble()) ?: return
        val b = cam.unproject(to.x.toDouble(), to.y.toDouble()) ?: return
        centerX = (centerX + a[0] - b[0]).coerceIn(0.0, 1.0)
        centerY = (centerY + a[1] - b[1]).coerceIn(0.0, 1.0)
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
    /** Pinch and rotate around the camera's centre (Follow keeps the position there) instead of the fingers. */
    zoomAroundCenter: Boolean = false,
    /** Called when the user drags the map with one finger (Follow then stops following the position). */
    onUserMove: () -> Unit = {},
    /** Called when the user turns the map with two fingers (Follow then stops turning it to the heading). */
    onUserRotate: () -> Unit = {},
    /** Shows the compass even with north up, flat (Follow's heading-up mode). */
    showCompass: Boolean = false,
    /** Tap on the compass: back to north up and flat. */
    onCompass: () -> Unit = { state.northUp() },
) {
    val version by (cache?.version ?: noTiles).collectAsState()
    val bg = Color(cache?.style?.background ?: android.graphics.Color.BLACK)
    val trackColor = Color(cache?.style?.track ?: android.graphics.Color.WHITE)
    val casingColor = Color(cache?.style?.trackCasing ?: android.graphics.Color.BLACK)
    val compassVisible = showCompass || !state.isNorthUp
    // Read inside the gesture loop, which mustn't restart mid-gesture when these change.
    val compassNow by rememberUpdatedState(compassVisible)
    val onMove by rememberUpdatedState(onUserMove)
    val onRotate by rememberUpdatedState(onUserRotate)
    val onCompassTap by rememberUpdatedState(onCompass)
    val aroundCenter by rememberUpdatedState(zoomAroundCenter)

    Canvas(
        modifier.clipToBounds().pointerInput(state) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var moved = 0f
                var mode = Gesture.Undecided
                var turned = 0f
                var lastDistance = -1f
                do {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    val w = size.width; val h = size.height
                    if (pressed.size >= 2) {
                        val a = pressed[0]; val b = pressed[1]
                        val dA = a.position - a.previousPosition
                        val dB = b.position - b.previousPosition
                        val dist = (a.position - b.position).getDistance()
                        if (mode == Gesture.Undecided || mode == Gesture.Pan) {
                            moved += (dA.getDistance() + dB.getDistance()) / 2
                            if (lastDistance < 0) lastDistance = dist
                            if (moved > SLOP_PX) {
                                // Both fingers going the same way, up or down, without spreading: tilt.
                                val vertical = dA.y * dB.y > 0 && abs(dA.y + dB.y) > 1.5f * abs(dA.x + dB.x)
                                mode = if (vertical && abs(dist - lastDistance) < moved * 0.5f) Gesture.Tilt else Gesture.Transform
                            }
                        }
                        when (mode) {
                            Gesture.Tilt -> state.tiltBy(-(dA.y + dB.y) / 2 * TILT_PER_PX)
                            Gesture.Transform -> {
                                val focus = if (aroundCenter) anchor(state, w, h) else event.calculateCentroid()
                                val factor = event.calculateZoom()
                                if (factor != 1f) state.zoomAround(factor, focus, w, h)
                                val rotation = event.calculateRotation()
                                turned += rotation
                                // Turning starts only past a clear twist, so pinching doesn't spin the map.
                                if (abs(turned) > ROTATE_THRESHOLD_DEG && rotation != 0f) {
                                    state.rotateAround(rotation, focus, w, h)
                                    onRotate()
                                }
                                if (!aroundCenter) {
                                    val c = event.calculateCentroid()
                                    val pan = event.calculatePan()
                                    if (pan != Offset.Zero) state.panBy(c - pan, c, w, h)
                                }
                            }
                            else -> {}
                        }
                    } else if (pressed.size == 1 && mode != Gesture.Tilt && mode != Gesture.Transform) {
                        val c = pressed[0]
                        val d = c.position - c.previousPosition
                        moved += d.getDistance()
                        if (moved > SLOP_PX) mode = Gesture.Pan
                        if (mode == Gesture.Pan && d != Offset.Zero) {
                            state.panBy(c.previousPosition, c.position, w, h)
                            onMove()
                        }
                    }
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                } while (event.changes.any { it.pressed })
                if (mode == Gesture.Undecided && compassNow) {
                    val c = compassCenter(size.width.toFloat())
                    if ((down.position - c).getDistance() < COMPASS_R * 1.8f) onCompassTap()
                }
            }
        },
    ) {
        if (track != null && !state.framed) state.frame(track, size.width, size.height)
        drawRect(bg)
        @Suppress("UNUSED_EXPRESSION") version // redraw when tiles arrive

        val cam = state.camera(size.width, size.height)
        val tz = Mercator.tileZoom(cam.zoom)
        val p = FloatArray(2)
        /** Screen point of a world point, or null behind the camera or past the far edge. */
        fun at(wx: Double, wy: Double): Offset? {
            val z = cam.project(wx, wy, p)
            return if (z < cam.nearDepth || z > cam.farDepth) null else Offset(p[0], p[1])
        }

        val labels = ArrayList<MapLabel>()
        if (cache != null && Mercator.dataZoom(tz) >= 0) drawTiles(cache, cam, tz, labels)

        if (track != null) {
            val w = if (tz >= 14) 14f else 12f
            val path = Path()
            var lastX = Float.NaN
            var lastY = Float.NaN
            var open = false
            for (i in track.x.indices) {
                val q = at(track.x[i], track.y[i])
                if (q == null) { open = false; continue }
                if (!open) { path.moveTo(q.x, q.y); open = true }
                else if (i == track.x.size - 1 || abs(q.x - lastX) + abs(q.y - lastY) >= 2f) path.lineTo(q.x, q.y) else continue
                lastX = q.x; lastY = q.y
            }
            drawPath(path, casingColor, style = Stroke(w + 6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path, trackColor, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawDirection(track, cam, ::at, trackColor, casingColor)
            // Start, where the user begins walking: a ring.
            val s0 = if (track.reversed) track.x.size - 1 else 0
            at(track.x[s0], track.y[s0])?.let {
                drawCircle(casingColor, 16f, it)
                drawCircle(trackColor, 11f, it, style = Stroke(6f))
            }
            // Waypoints: small diamonds, over the track.
            track.waypoints.forEach { (wx, wy, _) ->
                val q = at(wx, wy) ?: return@forEach
                if (q.x !in -20f..size.width + 20f || q.y !in -20f..size.height + 20f) return@forEach
                drawPath(diamond(q, 15f), casingColor)
                drawPath(diamond(q, 10f), trackColor)
            }
        }

        drawHorizon(cam, bg)

        // Labels over the track, with a halo, so names along it stay readable.
        // The attribution line along the bottom left is kept clear.
        val placed = arrayListOf(RectF(0f, size.height - ATTRIBUTION_STRIP_PX, size.width * 0.85f, size.height))
        if (compassVisible) {
            val c = compassCenter(size.width)
            placed.add(RectF(c.x - COMPASS_R * 1.5f, c.y - COMPASS_R * 1.5f, c.x + COMPASS_R * 1.5f, c.y + COMPASS_R * 1.5f))
        }
        // Waypoint names first: they're the walker's own, so they win over the map's.
        if (track != null && cam.zoom >= WAYPOINT_NAMES_ZOOM) {
            track.waypoints.forEach { (wx, wy, name) ->
                if (name == null || cam.depth(wx, wy) > cam.focal * LABEL_MAX_DEPTH) return@forEach
                val q = at(wx, wy) ?: return@forEach
                place(placed, name, q.x, q.y - 30f, 24f, false, cache?.style)
            }
        }
        if (cache != null) {
            labels.sortWith(compareBy({ it.priority }, { it.wy }, { it.wx }))
            for (l in labels) {
                if (cam.depth(l.wx, l.wy) > cam.focal * LABEL_MAX_DEPTH) continue
                val q = at(l.wx, l.wy) ?: continue
                place(placed, l.text, q.x, q.y + l.dyPx, l.sizePx, l.bold, cache.style)
            }
        }

        if (marker != null) at(marker.x, marker.y)?.let { q ->
            drawCircle(casingColor, 26f, q)
            if (marker.usable) drawCircle(trackColor, 20f, q) else drawCircle(trackColor, 17f, q, style = Stroke(6f))
        }

        if (compassVisible) drawCompass(compassCenter(size.width), cam.bearing, trackColor, casingColor)
    }
}

private enum class Gesture { Undecided, Pan, Tilt, Transform }

/** Screen position of the camera's centre: where Follow keeps the walker. */
private fun anchor(state: MapViewState, width: Int, height: Int): Offset {
    val cam = state.camera(width.toFloat(), height.toFloat())
    return Offset(cam.anchorX.toFloat(), cam.anchorY.toFloat())
}

private fun compassCenter(width: Float) = Offset(width - COMPASS_R - 28f, COMPASS_R + 28f)

/** A needle pointing north: the white half north, the hollow half south, in a dark disc. */
private fun DrawScope.drawCompass(c: Offset, bearing: Double, fg: Color, bg: Color) {
    drawCircle(bg, COMPASS_R, c)
    drawCircle(fg, COMPASS_R, c, style = Stroke(3f))
    val a = -bearing // north on screen, clockwise from up
    val ux = sin(a).toFloat(); val uy = -cos(a).toFloat()
    val len = COMPASS_R * 0.72f; val half = COMPASS_R * 0.26f
    val tip = Offset(c.x + ux * len, c.y + uy * len)
    val tail = Offset(c.x - ux * len, c.y - uy * len)
    val l = Offset(c.x - uy * half, c.y + ux * half)
    val r = Offset(c.x + uy * half, c.y - ux * half)
    drawPath(Path().apply { moveTo(tip.x, tip.y); lineTo(l.x, l.y); lineTo(r.x, r.y); close() }, fg)
    drawPath(Path().apply { moveTo(tail.x, tail.y); lineTo(l.x, l.y); lineTo(r.x, r.y); close() }, fg, style = Stroke(3f, join = StrokeJoin.Round))
}

/** Above the map's far edge: the background, fading into the map so the edge doesn't show. */
private fun DrawScope.drawHorizon(cam: Camera, bg: Color) {
    val y = cam.farY.toFloat()
    if (y <= 0f) return
    drawRect(bg, size = Size(size.width, y))
    val fade = size.height * 0.22f
    drawRect(
        Brush.verticalGradient(0f to bg, 1f to bg.copy(alpha = 0f), startY = y - 1f, endY = y + fade),
        topLeft = Offset(0f, y - 1f), size = Size(size.width, fade + 1f),
    )
}

/**
 * Tiles under the camera. Near the camera they're drawn at whole zoom [tz]; farther away, where
 * the map shrinks, at coarser zooms, so a tilted view needs about as many tiles as a flat one.
 * A tile not drawn yet is stood in for by its parent or its children when they're in memory.
 * Labels of the tiles drawn go to [labels].
 */
private fun DrawScope.drawTiles(cache: TileCache, cam: Camera, tz: Int, labels: ArrayList<MapLabel>) {
    val top = maxOf(0.0, cam.farY + 1)
    val corners = listOf(
        cam.unproject(0.0, size.height.toDouble()), cam.unproject(size.width.toDouble(), size.height.toDouble()),
        cam.unproject(0.0, top), cam.unproject(size.width.toDouble(), top),
    ).filterNotNull()
    if (corners.isEmpty()) return
    val start = maxOf(Mercator.MIN_MAP_ZOOM, tz - MAX_LOD_STEPS).coerceAtMost(tz)
    val n = 1 shl start
    val x0 = floor(corners.minOf { it[0] } * n).toInt().coerceIn(0, n - 1)
    val x1 = floor(corners.maxOf { it[0] } * n).toInt().coerceIn(0, n - 1)
    val y0 = floor(corners.minOf { it[1] } * n).toInt().coerceIn(0, n - 1)
    val y1 = floor(corners.maxOf { it[1] } * n).toInt().coerceIn(0, n - 1)
    val ctx = TileDraw(cache, cam, tz, labels)
    for (ty in y0..y1) for (tx in x0..x1) collect(ctx, start, tx, ty)
    // The cache holds so many tiles: the nearest ones get them, the rest show what's in memory.
    // Asked for far to near, as the cache draws the last asked first.
    val byNear = ctx.leaves.sortedBy { it.near }
    val budget = cache.capacity - MAX_ANCESTORS - 2
    for ((i, leaf) in byNear.withIndex().reversed()) drawLeaf(ctx, leaf, wanted = i < budget)
}

private class TileDraw(val cache: TileCache, val cam: Camera, val tz: Int, val labels: ArrayList<MapLabel>) {
    val pt = FloatArray(2)
    val dst = FloatArray(8)
    val src = FloatArray(8)
    val matrix = Matrix()
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    val leaves = ArrayList<Leaf>()
    val ancestors = HashSet<Long>()

    /** Projects tile ([z], [tx], [ty]) into [dst]; returns its nearest and farthest depths. */
    fun quad(z: Int, tx: Int, ty: Int, out: FloatArray): Pair<Double, Double> {
        val n = (1 shl z).toDouble()
        var near = Double.MAX_VALUE; var far = 0.0
        for (i in 0..3) {
            val wx = (tx + (i and 1)) / n
            val wy = (ty + (i shr 1)) / n
            val d = cam.project(wx, wy, pt)
            out[i * 2] = pt[0]; out[i * 2 + 1] = pt[1]
            near = minOf(near, d); far = maxOf(far, d)
        }
        return near to far
    }
}

private class Leaf(val z: Int, val tx: Int, val ty: Int, val quad: FloatArray, val near: Double)

/** Finds the tiles to draw under tile ([z], [tx], [ty]), splitting it where it's near the camera. */
private fun DrawScope.collect(c: TileDraw, z: Int, tx: Int, ty: Int) {
    val d = FloatArray(8)
    val (near, far) = c.quad(z, tx, ty, d)
    if (near > c.cam.farDepth) return
    if (near < c.cam.nearDepth || far <= 1e-6) {
        // Reaches behind the camera: split until the pieces don't, or give up below the screen.
        if (z < c.tz + 1) for (dy in 0..1) for (dx in 0..1) collect(c, z + 1, tx * 2 + dx, ty * 2 + dy)
        return
    }
    val l = minOf(d[0], d[2], d[4], d[6]); val r = maxOf(d[0], d[2], d[4], d[6])
    val t = minOf(d[1], d[3], d[5], d[7]); val b = maxOf(d[1], d[3], d[5], d[7])
    if (r < 0 || l > size.width || b < 0 || t > size.height) return
    // Coarser where things are drawn smaller than at the centre.
    val shrink = near / c.cam.focal * LOD_BIAS
    val want = if (shrink <= 1.0) c.tz else (c.tz - floor(log2(shrink)).toInt()).coerceAtLeast(Mercator.MIN_MAP_ZOOM)
    if (z < want) {
        for (dy in 0..1) for (dx in 0..1) collect(c, z + 1, tx * 2 + dx, ty * 2 + dy)
        return
    }
    if (Mercator.dataZoom(z) < 0) return
    c.leaves.add(Leaf(z, tx, ty, d, near))
}

private fun DrawScope.drawLeaf(c: TileDraw, leaf: Leaf, wanted: Boolean) {
    val z = leaf.z; val tx = leaf.tx; val ty = leaf.ty; val d = leaf.quad
    val bmp = if (wanted) c.cache.get(z, tx, ty) else c.cache.peek(z, tx, ty)
    if (bmp != null) {
        blit(c, bmp, 0f, 0f, bmp.width.toFloat(), d)
        c.labels.addAll(c.cache.labels(z, tx, ty))
        return
    }
    if (c.cache.isEmpty(z, tx, ty)) {
        // Outside the downloaded corridor: the coarser overview zooms reach much farther.
        drawAncestor(c, z, tx, ty, d)
        return
    }
    // Parent: the quarter of it covering this tile.
    val parent = c.cache.peek(z - 1, tx shr 1, ty shr 1)
    if (parent != null) {
        val half = parent.width / 2f
        blit(c, parent, (tx and 1) * half, (ty and 1) * half, half, d)
        return
    }
    // Children: each in its quarter.
    val sub = FloatArray(8)
    for (dy in 0..1) for (dx in 0..1) {
        val ch = c.cache.peek(z + 1, tx * 2 + dx, ty * 2 + dy) ?: continue
        c.quad(z + 1, tx * 2 + dx, ty * 2 + dy, sub)
        blit(c, ch, 0f, 0f, ch.width.toFloat(), sub)
    }
}

/**
 * The part of a coarser tile with data covering tile ([z], [tx], [ty]). Only the data zooms
 * (11, then 8) are tried: their few large tiles stand in for everything outside the corridor.
 */
private fun DrawScope.drawAncestor(c: TileDraw, z: Int, tx: Int, ty: Int, d: FloatArray) {
    val own = Mercator.dataZoom(z)
    for (az in DATA_ZOOMS) {
        if (az >= own || az > z) continue
        val k = z - az
        val ax = tx shr k; val ay = ty shr k
        if (c.cache.isEmpty(az, ax, ay)) continue
        val key = (az.toLong() shl 50) or (ax.toLong() shl 25) or ay.toLong()
        val ask = key in c.ancestors || (c.ancestors.size < MAX_ANCESTORS && c.ancestors.add(key))
        val a = (if (ask) c.cache.get(az, ax, ay) else c.cache.peek(az, ax, ay)) ?: return
        val side = a.width.toFloat() / (1 shl k)
        // Blown up past a few times its size it's only a blur: rather leave the ground empty.
        if (screenEdge(d) > side * MAX_STANDIN_SCALE) return
        val mask = (1 shl k) - 1
        blit(c, a, (tx and mask) * side, (ty and mask) * side, side, d)
        return
    }
}

private val DATA_ZOOMS = intArrayOf(11, 8)

/** Longest edge of the screen quad [d], in pixels. */
private fun screenEdge(d: FloatArray): Float {
    var m = 0f
    for (i in 0..3) {
        val j = (i + 1) % 4
        m = maxOf(m, kotlin.math.hypot(d[j * 2] - d[i * 2], d[j * 2 + 1] - d[i * 2 + 1]))
    }
    return m
}

/** Draws the square ([sx], [sy], [side]) of [bmp] onto the quad [dst] (corners: TL, TR, BL, BR). */
private fun DrawScope.blit(c: TileDraw, bmp: Bitmap, sx: Float, sy: Float, side: Float, dst: FloatArray) {
    val s = c.src
    s[0] = sx; s[1] = sy; s[2] = sx + side; s[3] = sy; s[4] = sx; s[5] = sy + side; s[6] = sx + side; s[7] = sy + side
    // Grow the quad by a hair around its centre, so neighbouring tiles meet with no seam.
    val mx = (dst[0] + dst[2] + dst[4] + dst[6]) / 4; val my = (dst[1] + dst[3] + dst[5] + dst[7]) / 4
    val g = FloatArray(8) { i -> if (i % 2 == 0) mx + (dst[i] - mx) * SEAM_GROW else my + (dst[i] - my) * SEAM_GROW }
    if (!c.matrix.setPolyToPoly(s, 0, g, 0, 4)) return
    drawIntoCanvas { it.nativeCanvas.drawBitmap(bmp, c.matrix, c.paint) }
}

private fun diamond(c: Offset, r: Float) = Path().apply {
    moveTo(c.x, c.y - r); lineTo(c.x + r, c.y); lineTo(c.x, c.y + r); lineTo(c.x - r, c.y); close()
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
private const val SLOP_PX = 18f
private const val ROTATE_THRESHOLD_DEG = 12f
private val TILT_PER_PX = Math.toRadians(0.2)
private const val COMPASS_R = 34f
/** Labels farther than this (in centre depths) are too small to be worth a place. */
private const val LABEL_MAX_DEPTH = 2.6
private const val MAX_LOD_STEPS = 4
private const val SEAM_GROW = 1.004f
/** Tiles drop to a coarser zoom once drawn at under about 1 / LOD_BIAS of their size. */
private const val LOD_BIAS = 1.6
/** Coarse stand-in tiles asked for per frame, outside the corridor. */
private const val MAX_ANCESTORS = 4
/** Most a stand-in tile from a coarser zoom may be enlarged on screen. */
private const val MAX_STANDIN_SCALE = 3f

/**
 * Chevrons pointing the way the track is walked (loops need it most). They sit at fixed
 * distances along the track, so they move with the map while zooming; the spacing halves or
 * doubles with each whole zoom level, which only adds or drops every other one. Chevrons on
 * tight bends, or too close to one already drawn, are skipped.
 */
private fun DrawScope.drawDirection(
    track: TrackOverlay, cam: Camera, at: (Double, Double) -> Offset?, color: Color, casing: Color,
) {
    if (track.x.size < 2) return
    val spacing = CHEVRON_SPACING_PX / Mercator.worldPx(floor(cam.zoom))
    val half = CHEVRON_HALF_PX
    val probe = half * 3 / cam.scale // world length either side used to test the bend
    val drawn = ArrayList<Offset>()
    var k = 1
    while (k * spacing < track.length - spacing / 2) {
        val walked = k++ * spacing
        val d = if (track.reversed) track.length - walked else walked
        val (wx, wy, _) = track.at(d)
        if (cam.depth(wx, wy) > cam.focal * LABEL_MAX_DEPTH) continue
        val p = at(wx, wy) ?: continue
        if (p.x !in -half..size.width + half || p.y !in -half..size.height + half) continue
        if (drawn.any { (it - p).getDistanceSquared() < (half * 4).pow(2) }) continue
        val (ax, ay, _) = track.at(d - probe)
        val (bx, by, _) = track.at(d + probe)
        val h1 = atan2(wy - ay, wx - ax)
        val h2 = atan2(by - wy, bx - wx)
        var bend = abs(h2 - h1)
        if (bend > Math.PI) bend = 2 * Math.PI - bend
        if (bend > Math.toRadians(35.0)) continue
        // Heading on screen, from the projected neighbours: follows rotation and tilt.
        val pa = at(ax, ay) ?: continue
        val pb = at(bx, by) ?: continue
        var heading = atan2((pb.y - pa.y).toDouble(), (pb.x - pa.x).toDouble())
        if (track.reversed) heading += Math.PI
        val ux = cos(heading).toFloat(); val uy = sin(heading).toFloat()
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
