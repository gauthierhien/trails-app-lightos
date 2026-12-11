package com.gauthierhien.trails

import java.io.File

/** The few choices Trails keeps, one small file each in the app's private storage. */
class TrailsSettings(filesDir: File) {
    private val dir = File(filesDir, "settings")

    /** Keep the screen on while Follow shows; off by default (screen off pauses the GPS). */
    var keepScreenOn: Boolean
        get() = File(dir, "keep_screen_on").exists()
        set(value) {
            val f = File(dir, "keep_screen_on")
            runCatching { if (value) { dir.mkdirs(); f.writeText("1") } else f.delete() }
        }
}

/** Short credit shown on every map; the full list is in About. */
const val MAP_CREDIT = "© OpenStreetMap · OpenFreeMap · OpenMapTiles · Terrain Tiles"
