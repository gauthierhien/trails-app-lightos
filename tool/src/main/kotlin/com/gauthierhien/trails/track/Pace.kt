package com.gauthierhien.trails.track

import kotlin.math.max
import kotlin.math.min

/**
 * Standard pace used when the file carries no times. Walking follows DIN 33466 (the rule behind
 * hiking signposts in the Alps): 4 km/h on the flat, 300 m/h up, 500 m/h down, and the total is
 * the larger of the horizontal and vertical times plus half the smaller. Running and cycling use
 * the same rule with their own speeds; on a bike, descents cost no extra time.
 */
enum class Activity(val flatKmh: Double, val climbMPerH: Double, val descentMPerH: Double?) {
    Walk(4.0, 300.0, 500.0),
    Run(9.0, 600.0, 1_000.0),
    RoadBike(25.0, 1_000.0, null),
    Bike(18.0, 700.0, null),
    MountainBike(12.0, 500.0, null);

    fun estimateS(distanceM: Double, climbM: Double, descentM: Double): Double {
        val horizontalH = distanceM / 1_000 / flatKmh
        val verticalH = climbM / climbMPerH + (descentMPerH?.let { descentM / it } ?: 0.0)
        return (max(horizontalH, verticalH) + min(horizontalH, verticalH) / 2) * 3_600
    }

    companion object {
        /** From the GPX `<type>` (Komoot, Strava, Garmin wordings). Unknown or missing = walk. */
        fun fromGpxType(type: String?): Activity {
            val t = type?.lowercase() ?: return Walk
            return when {
                "mtb" in t || "mountain" in t -> MountainBike
                "race" in t || "road" in t -> RoadBike
                "bike" in t || "cycl" in t || "bicycle" in t || "gravel" in t || "velo" in t -> Bike
                "run" in t || "jog" in t -> Run
                else -> Walk
            }
        }
    }
}
