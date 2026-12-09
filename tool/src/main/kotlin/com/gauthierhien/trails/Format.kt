package com.gauthierhien.trails

import java.util.Locale
import kotlin.math.roundToInt

object Format {
    /** "850 m" under 1 km, "4.2 km" under 100 km, "142 km" above. */
    fun distance(metres: Double): String = when {
        metres < 1_000 -> "${(metres / 10).roundToInt() * 10} m"
        metres < 100_000 -> String.format(Locale.US, "%.1f km", metres / 1_000)
        else -> "${(metres / 1_000).roundToInt()} km"
    }

    /** "1,250 m" */
    fun elevation(metres: Double): String = String.format(Locale.US, "%,d m", metres.roundToInt())

    fun summary(distanceM: Double, gainM: Double, hasElevation: Boolean): String =
        if (hasElevation) "${distance(distanceM)} · ${elevation(gainM)} D+" else distance(distanceM)
}
