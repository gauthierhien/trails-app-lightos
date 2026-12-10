package com.gauthierhien.trails.render

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.gauthierhien.trails.track.TrackProfile
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.roundToInt

/** A track projected once to world units, for drawing on top of the map, in the walked direction. */
class TrackOverlay(profile: TrackProfile, val reversed: Boolean = false) {
    val x = DoubleArray(profile.size) { Mercator.x(profile.lon[it]) }
    val y = DoubleArray(profile.size) { Mercator.y(profile.lat[it]) }
    val minX = x.min(); val maxX = x.max()
    val minY = y.min(); val maxY = y.max()
}

/**
 * Where the map looks: centre in world units and a whole display zoom. During a pinch the tiles
 * are scaled by [gestureScale]; on release the zoom snaps to the nearest whole level, no animation.
 */
class MapViewState {
    var centerX by mutableDoubleStateOf(0.5)
    var centerY by mutableDoubleStateOf(0.5)
    var zoom by mutableIntStateOf(Mercator.MIN_ZOOM)
    var gestureScale by mutableFloatStateOf(1f)
    var framed by mutableStateOf(false)

    fun zoomBy(delta: Int) {
        zoom = (zoom + delta).coerceIn(Mercator.MIN_ZOOM, Mercator.MAX_ZOOM)
    }

    fun frame(t: TrackOverlay, widthPx: Float, heightPx: Float) {
        centerX = (t.minX + t.maxX) / 2
        centerY = (t.minY + t.maxY) / 2
        zoom = Mercator.fitZoom(t.minX, t.minY, t.maxX, t.maxY, widthPx * 0.85f, heightPx * 0.85f)
        framed = true
    }

    internal fun scalePx() = Mercator.worldPx(zoom) * gestureScale
}

@Composable
fun MapView(state: MapViewState, cache: TileCache?, track: TrackOverlay?, modifier: Modifier = Modifier) {
    val version by (cache?.version ?: remember0).collectAsState()
    val bg = Color(cache?.let { it.style.background } ?: android.graphics.Color.BLACK)
    val trackColor = Color(cache?.style?.track ?: android.graphics.Color.WHITE)
    val casingColor = Color(cache?.style?.trackCasing ?: android.graphics.Color.BLACK)

    Canvas(
        modifier.clipToBounds().pointerInput(state) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val event = awaitPointerEvent()
                    val pan = event.calculatePan()
                    val zoomChange = event.calculateZoom()
                    if (zoomChange != 1f) {
                        val next = state.gestureScale * zoomChange
                        val z = state.zoom + log2(next)
                        if (z in Mercator.MIN_ZOOM - 0.5f..Mercator.MAX_ZOOM + 0.5f) state.gestureScale = next
                    }
                    if (pan != Offset.Zero) {
                        val s = state.scalePx()
                        state.centerX = (state.centerX - pan.x / s).coerceIn(0.0, 1.0)
                        state.centerY = (state.centerY - pan.y / s).coerceIn(0.0, 1.0)
                    }
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                } while (event.changes.any { it.pressed })
                if (state.gestureScale != 1f) {
                    val steps = log2(state.gestureScale).roundToInt()
                    state.gestureScale = 1f
                    state.zoomBy(steps)
                }
            }
        },
    ) {
        if (track != null && !state.framed) state.frame(track, size.width, size.height)
        drawRect(bg)
        @Suppress("UNUSED_EXPRESSION") version // redraw when tiles arrive

        val z = state.zoom
        val s = state.scalePx()
        val cx = state.centerX
        val cy = state.centerY
        fun sx(wx: Double) = ((wx - cx) * s + size.width / 2).toFloat()
        fun sy(wy: Double) = ((wy - cy) * s + size.height / 2).toFloat()

        // Tiles.
        if (cache != null && Mercator.dataZoom(z) >= 0) {
            val n = 1 shl z
            val tilePx = Mercator.TILE_PX * state.gestureScale
            val left = cx - size.width / 2 / s
            val top = cy - size.height / 2 / s
            val x0 = floor(left * n).toInt().coerceAtLeast(0)
            val y0 = floor(top * n).toInt().coerceAtLeast(0)
            val x1 = floor((left + size.width / s) * n).toInt().coerceAtMost(n - 1)
            val y1 = floor((top + size.height / s) * n).toInt().coerceAtMost(n - 1)
            for (ty in y0..y1) for (tx in x0..x1) {
                val bmp = cache.get(z, tx, ty) ?: continue
                val ox = sx(tx.toDouble() / n)
                val oy = sy(ty.toDouble() / n)
                drawImage(
                    bmp.asImageBitmap(),
                    dstOffset = IntOffset(ox.roundToInt(), oy.roundToInt()),
                    dstSize = IntSize(tilePx.roundToInt() + 1, tilePx.roundToInt() + 1),
                )
            }
        }

        // Track on top, thinned to about one point per 2 px.
        if (track != null) {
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
            val w = (if (z >= 14) 14f else 12f)
            drawPath(path, casingColor, style = Stroke(w + 6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path, trackColor, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawDirection(track, ::sx, ::sy, w, trackColor, casingColor)
            // Start, where the user begins walking: a ring.
            val s0 = if (track.reversed) track.x.size - 1 else 0
            drawCircle(casingColor, 16f, Offset(sx(track.x[s0]), sy(track.y[s0])))
            drawCircle(trackColor, 11f, Offset(sx(track.x[s0]), sy(track.y[s0])), style = Stroke(6f))
        }
    }
}

/** Chevrons astride the line every ~220 px, pointing the way it's walked (loops need it most). */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDirection(
    track: TrackOverlay, sx: (Double) -> Float, sy: (Double) -> Float, w: Float, color: Color, casing: Color,
) {
    val n = track.x.size
    if (n < 2) return
    val step = 220f
    var carried = step / 2
    var px = sx(track.x[0]); var py = sy(track.y[0])
    for (i in 1 until n) {
        val qx = sx(track.x[i]); val qy = sy(track.y[i])
        val dx = qx - px; val dy = qy - py
        val len = kotlin.math.sqrt(dx * dx + dy * dy)
        if (len <= 0f) continue
        var t = carried
        while (t <= len) {
            val cx = px + dx * t / len; val cy = py + dy * t / len
            if (cx in -20f..size.width + 20f && cy in -20f..size.height + 20f) {
                var ux = dx / len; var uy = dy / len
                if (track.reversed) { ux = -ux; uy = -uy }
                val a = w * 1.3f
                val tip = Offset(cx + ux * a, cy + uy * a)
                val l = Offset(cx - ux * a - uy * a, cy - uy * a + ux * a)
                val r = Offset(cx - ux * a + uy * a, cy - uy * a - ux * a)
                val chevron = Path().apply { moveTo(l.x, l.y); lineTo(tip.x, tip.y); lineTo(r.x, r.y) }
                drawPath(chevron, casing, style = Stroke(w * 0.6f + 8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(chevron, color, style = Stroke(w * 0.6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            t += step
        }
        carried = t - len
        px = qx; py = qy
    }
}

private val remember0 = kotlinx.coroutines.flow.MutableStateFlow(0)

