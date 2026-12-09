package com.gauthierhien.trails.corridor

/**
 * Every host Trails talks to, and the limits it promises them. Change a source here and nowhere
 * else. OpenFreeMap terms: user-started downloads only, at most 3,000 tiles and 50 MB per
 * download, 4 parallel requests, a unique User-Agent.
 */
object TileSources {
    const val USER_AGENT = "Trails-LightOS/1.0 (+https://github.com/gauthierhien/trails-app-lightos)"

    /** TileJSON; its `tiles` template carries a dated version, so it's read again at each run. */
    const val OPENFREEMAP_TILEJSON = "https://tiles.openfreemap.org/planet"
    const val TERRAIN_TEMPLATE = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png"

    const val MAX_TILES_PER_RUN = 3_000
    const val MAX_BYTES_PER_RUN = 50L * 1024 * 1024
    const val PARALLEL_REQUESTS = 4

    /** Rough sizes as downloaded, for estimates only (measured Dec 2026, mountain to city). */
    const val TYPICAL_VECTOR_BYTES = 40_000L
    const val TYPICAL_TERRAIN_BYTES = 110_000L

    fun url(template: String, key: TileKey): String =
        template.replace("{z}", key.z.toString()).replace("{x}", key.x.toString()).replace("{y}", key.y.toString())
}
