package com.gauthierhien.trails.follow

import java.io.File

/**
 * Where the walker was on each track, so a loop or an out-and-back resumes on the right pass
 * after LightOS stops the app. Forgotten after [TTL_MS]: a loop walked again another day must
 * start at its start, not at its end. One small file per track and direction.
 */
class FollowMemory(filesDir: File) {
    private val dir = File(filesDir, "follow")

    fun along(trackId: String, reversed: Boolean, nowMs: Long = System.currentTimeMillis()): Double? = runCatching {
        val (along, at) = File(dir, key(trackId, reversed)).readText().split(' ')
        along.toDouble().takeIf { nowMs - at.toLong() in 0..TTL_MS }
    }.getOrNull()

    fun save(trackId: String, reversed: Boolean, alongM: Double, nowMs: Long = System.currentTimeMillis()) {
        runCatching {
            dir.mkdirs()
            File(dir, key(trackId, reversed)).writeText("$alongM $nowMs")
        }
    }

    private fun key(trackId: String, reversed: Boolean) = if (reversed) "$trackId-r" else trackId

    companion object {
        const val TTL_MS = 12 * 3_600_000L
    }
}
