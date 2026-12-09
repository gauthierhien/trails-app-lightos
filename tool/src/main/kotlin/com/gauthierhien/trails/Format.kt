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

    /** "45 min", "1h05", "9h11" */
    fun duration(seconds: Double): String {
        val minutes = (seconds / 60).roundToInt()
        return if (minutes < 60) "$minutes min" else String.format(Locale.US, "%dh%02d", minutes / 60, minutes % 60)
    }

    /** "34.9 km · 1,319 m D+ · 9h11" */
    fun summary(distanceM: Double, gainM: Double, hasElevation: Boolean, durationS: Double? = null): String =
        listOfNotNull(
            distance(distanceM),
            if (hasElevation) "${elevation(gainM)} D+" else null,
            durationS?.takeIf { it > 0 }?.let(::duration),
        ).joinToString(" · ")
}
