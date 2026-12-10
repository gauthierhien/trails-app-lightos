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

    /** "34.9 km · 1,319 m D+ · 9h11"; "≈ 1,320 m D+" when the elevation comes from the relief model. */
    fun summary(
        distanceM: Double, gainM: Double, hasElevation: Boolean, durationS: Double? = null, approximate: Boolean = false,
    ): String =
        listOfNotNull(
            distance(distanceM),
            if (hasElevation) "${if (approximate) "≈ " else ""}${elevation(gainM)} D+" else null,
            durationS?.takeIf { it > 0 }?.let(::duration),
        ).joinToString(" · ")

    /** "18.7 km left · 640 m D+ left" */
    fun remaining(distanceM: Double, climbM: Double, hasElevation: Boolean, approximate: Boolean): String =
        listOfNotNull(
            "${distance(distanceM)} left",
            if (hasElevation) "${if (approximate) "≈ " else ""}${elevation(climbM)} D+ left" else null,
        ).joinToString(" · ")

    /** Why the position isn't used: "GPS fix 2 min old", "GPS accuracy 80 m". */
    fun fixStatus(fix: com.gauthierhien.trails.follow.Fix, nowMs: Long): String {
        val age = (nowMs - fix.timeMs) / 1000
        val acc = fix.accuracyM
        return when {
            age > com.gauthierhien.trails.follow.Fix.MAX_AGE_MS / 1000 ->
                if (age < 120) "GPS fix ${age}s old" else "GPS fix ${age / 60} min old"
            acc == null || acc < 0 -> "GPS accuracy unknown"
            else -> "GPS accuracy ${acc.roundToInt()} m"
        }
    }

    /** "3.4 MB", "820 KB" */
    fun megabytes(bytes: Long): String =
        if (bytes < 1_000_000) "${(bytes / 1_000).coerceAtLeast(if (bytes > 0) 1 else 0)} KB"
        else String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)

    /** Whole kilometres, for "Map ready to km 412". */
    fun km(metres: Double): String = (metres / 1_000).toInt().toString()

    /** A download failure in a few words. */
    fun failure(reason: String): String = when {
        reason.startsWith("HTTP 429") -> "the map server is busy. Try again later."
        reason.startsWith("HTTP") -> "the map server answered $reason."
        reason.startsWith("java.net.") || reason.startsWith("java.io.") || reason.startsWith("javax.net.") -> "the connection dropped ($reason)."
        else -> reason.replaceFirstChar { it.lowercase() } + "."
    }
}
