package com.gauthierhien.trails.render

import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Typeface

/**
 * Map colours, after Light's own Directions tool: black ground, roads in mid grey, buildings in
 * dark grey, white labels. LightOS shows everything in greyscale, so only luminance matters.
 */
class MapStyle(val dark: Boolean) {
    private fun grey(v: Int) = if (dark) Color.rgb(v, v, v) else Color.rgb(255 - v, 255 - v, 255 - v)

    val background = grey(0)
    val water = grey(40)
    val contour = grey(52)
    val contourIndex = grey(78)
    val waterLine = grey(70)
    val building = grey(48)
    val majorRoad = grey(150)
    val road = grey(128)
    val minorRoad = grey(100)
    val trail = grey(175)
    val rail = grey(90)
    val label = grey(235)
    val labelHalo = grey(0)
    val track = grey(255)
    val trackCasing = grey(0)

    fun line(color: Int, width: Float, dash: FloatArray? = null) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        this.color = color
        strokeWidth = width
        strokeCap = if (dash == null) Paint.Cap.ROUND else Paint.Cap.BUTT
        strokeJoin = Paint.Join.ROUND
        dash?.let { pathEffect = DashPathEffect(it, 0f) }
    }

    fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; this.color = color }

    private val textPaints = HashMap<Triple<Float, Boolean, Boolean>, Paint>()

    /** Text paints are kept: labels are placed again on every frame. Don't modify the result. */
    fun text(sizePx: Float, bold: Boolean = false, halo: Boolean = false): Paint = synchronized(textPaints) {
        textPaints.getOrPut(Triple(sizePx, bold, halo)) { newText(sizePx, bold, halo) }
    }

    private fun newText(sizePx: Float, bold: Boolean, halo: Boolean) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sizePx
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        textAlign = Paint.Align.CENTER
        if (halo) {
            style = Paint.Style.STROKE
            strokeWidth = sizePx / 5
            strokeJoin = Paint.Join.ROUND
            color = labelHalo
        } else {
            style = Paint.Style.FILL
            color = label
        }
    }
}
