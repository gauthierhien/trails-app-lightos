package com.gauthierhien.trails.render

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import com.gauthierhien.trails.Format
import com.gauthierhien.trails.track.TrackProfile
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.gridUnitsAsDp
import kotlin.math.ceil
import kotlin.math.floor

/** Elevation along the track in the walked direction, from x = 0 at the walker's start. */
class ElevationSeries(profile: TrackProfile, reversed: Boolean) {
    val distanceM = profile.distanceM.toDouble()
    /** Walked distance and elevation of each point that has one, in walking order. */
    val x: DoubleArray
    val y: FloatArray
    val minM: Float
    val maxM: Float

    init {
        val idx = (0 until profile.size).filter { !profile.ele[it].isNaN() }.let { if (reversed) it.reversed() else it }
        x = DoubleArray(idx.size) { val d = profile.cumDistM[idx[it]].toDouble(); if (reversed) distanceM - d else d }
        y = FloatArray(idx.size) { profile.ele[idx[it]] }
        minM = y.minOrNull() ?: 0f
        maxM = y.maxOrNull() ?: 0f
    }

    val isEmpty get() = x.size < 2

    /** Elevation at walked distance [d], interpolated. */
    fun at(d: Double): Float {
        if (isEmpty) return minM
        var lo = 0
        var hi = x.size - 1
        if (d <= x[0]) return y[0]
        if (d >= x[hi]) return y[hi]
        while (hi - lo > 1) { val m = (lo + hi) ushr 1; if (x[m] <= d) lo = m else hi = m }
        val t = if (x[hi] == x[lo]) 0.0 else (d - x[lo]) / (x[hi] - x[lo])
        return (y[lo] + t * (y[hi] - y[lo])).toFloat()
    }

    /** Vertical range rounded out to 50 m, at least 100 m tall so flat tracks don't look like cliffs. */
    fun range(): Pair<Float, Float> {
        var lo = floor(minM / 50f) * 50f
        var hi = ceil(maxM / 50f) * 50f
        if (hi - lo < 100f) { val mid = (lo + hi) / 2; lo = mid - 50f; hi = mid + 50f }
        return lo to hi
    }
}

/**
 * The whole track's elevation, walked direction left to right, with the altitude range and the
 * distance. [walkedM], when known, marks the walker on the curve and darkens what's left behind.
 */
@Composable
fun ProfileView(profile: TrackProfile, reversed: Boolean, walkedM: Double?, modifier: Modifier = Modifier) {
    val series = remember(profile, reversed) { ElevationSeries(profile, reversed) }
    val content = LightThemeTokens.colors.content
    val background = LightThemeTokens.colors.background
    Box(modifier) {
        if (series.isEmpty) {
            LightText("No elevation in this track", LightTextVariant.Copy, modifier = Modifier.align(Alignment.Center))
            return@Box
        }
        val (lo, hi) = series.range()
        val pad = 1f.gridUnitsAsDp()
        Canvas(Modifier.fillMaxSize().padding(start = pad, end = pad, top = pad * 1.6f, bottom = pad * 1.6f)) {
            val w = size.width
            val h = size.height
            fun sx(d: Double) = (d / series.distanceM.coerceAtLeast(1.0) * w).toFloat()
            fun sy(e: Float) = h - (e - lo) / (hi - lo) * h
            val line = Path()
            for (i in series.x.indices) {
                val px = sx(series.x[i]); val py = sy(series.y[i])
                if (i == 0) line.moveTo(px, py) else line.lineTo(px, py)
            }
            val area = Path().apply {
                addPath(line)
                lineTo(sx(series.x.last()), h); lineTo(sx(series.x.first()), h); close()
            }
            drawPath(area, Color(0xFF2A2A2A))
            // Baseline and top line of the range.
            drawLine(Color(0xFF555555), Offset(0f, h), Offset(w, h), 2f)
            drawLine(Color(0xFF555555), Offset(0f, 0f), Offset(w, 0f), 2f)
            drawPath(line, content, style = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            if (walkedM != null) {
                val d = walkedM.coerceIn(0.0, series.distanceM)
                val p = Offset(sx(d), sy(series.at(d)))
                drawLine(Color(0xFF888888), Offset(p.x, 0f), Offset(p.x, h), 2f)
                drawCircle(background, 22f, p)
                drawCircle(content, 16f, p)
            }
        }
        LightText(Format.elevation(hi.toDouble()), LightTextVariant.Superfine, lighten = true,
            modifier = Modifier.align(Alignment.TopStart).padding(horizontal = pad))
        LightText(Format.elevation(lo.toDouble()), LightTextVariant.Superfine, lighten = true,
            modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = pad))
        LightText(Format.distance(series.distanceM), LightTextVariant.Superfine, lighten = true,
            modifier = Modifier.align(Alignment.BottomEnd).padding(horizontal = pad))
    }
}
