package com.gauthierhien.trails

import com.gauthierhien.trails.mvt.MvtFeature
import com.gauthierhien.trails.mvt.MvtTile
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Fixtures: OpenFreeMap tiles around Lac Blanc (Chamonix), © OpenStreetMap contributors, OpenMapTiles. */
class MvtTileTest {
    private fun fixture(name: String) = File("src/test/resources/tiles/$name").readBytes()

    @Test
    fun `decodes a z14 mountain tile`() {
        val tile = MvtTile.decode(fixture("omt-14-8505-5830.pbf.gz"))
        val roads = tile["transportation"]!!
        assertEquals(4096, roads.extent)
        assertTrue(roads.features.isNotEmpty())
        assertTrue(roads.features.all { it.type == MvtFeature.Type.Line })
        val classes = roads.features.mapNotNull { it.string("class") }.toSet()
        assertTrue("path" in classes, "classes=$classes")
        // Coordinates stay near the tile (the buffer goes a little beyond).
        roads.features.flatMap { it.parts }.forEach { part ->
            assertEquals(0, part.size % 2)
            assertTrue(part.size >= 4)
            part.forEach { assertTrue(it in -1024..5120, "coord $it") }
        }
        assertTrue(tile["mountain_peak"]?.features.orEmpty().any { it.string("name") != null && it.number("ele") != null })
    }

    @Test
    fun `keeps only the layers asked for`() {
        val tile = MvtTile.decode(fixture("omt-11-1063-728.pbf.gz"), keep = setOf("water"))
        assertEquals(setOf("water"), tile.layers.keys)
        assertTrue(tile["water"]!!.features.all { it.type == MvtFeature.Type.Polygon })
    }

    @Test
    fun `decodes the z8 overview tile with places`() {
        val tile = MvtTile.decode(fixture("omt-8-132-91.pbf.gz"))
        val places = tile["place"]!!.features
        assertTrue(places.any { it.string("class") == "city" || it.string("class") == "town" })
        assertTrue(places.all { it.type == MvtFeature.Type.Point })
    }

    @Test
    fun `plain and gzip bytes give the same tile, and empty bytes an empty tile`() {
        val gz = fixture("omt-14-8505-5830.pbf.gz")
        val plain = java.util.zip.GZIPInputStream(gz.inputStream()).readBytes()
        assertEquals(
            MvtTile.decode(gz)["transportation"]!!.features.size,
            MvtTile.decode(plain)["transportation"]!!.features.size,
        )
        assertTrue(MvtTile.decode(ByteArray(0)).layers.isEmpty())
    }

    @Test
    fun `geometry commands from the MVT spec`() {
        // Spec example: LineTo after MoveTo(2,2): (2,2) (2,10) (10,10).
        val parts = MvtTile.decodeGeometry(intArrayOf(9, 4, 4, 18, 0, 16, 16, 0))
        assertEquals(listOf(2, 2, 2, 10, 10, 10), parts.single().toList())
        // Polygon with ClosePath; two MoveTo give two parts.
        val two = MvtTile.decodeGeometry(intArrayOf(9, 6, 12, 18, 10, 12, 24, 44, 15, 9, 0, 0, 10, 2, 0, 15))
        assertEquals(2, two.size)
    }
}
