package com.gauthierhien.trails

import com.gauthierhien.trails.corridor.CorridorDownloader
import com.gauthierhien.trails.corridor.CorridorPlan
import com.gauthierhien.trails.corridor.DownloadOutcome
import com.gauthierhien.trails.corridor.FetchResult
import com.gauthierhien.trails.corridor.TileCheck
import com.gauthierhien.trails.corridor.TileFetcher
import com.gauthierhien.trails.corridor.TileKey
import com.gauthierhien.trails.corridor.TileSources
import com.gauthierhien.trails.corridor.TileStorage
import com.gauthierhien.trails.track.Geo
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CorridorDownloaderTest {
    private val dir: File = Files.createTempDirectory("tiles").toFile()
    private val storage = TileStorage(dir)

    @AfterTest
    fun cleanUp() { dir.deleteRecursively() }

    private val plan: CorridorPlan = run {
        val n = 150 // about 15 km
        val lat = DoubleArray(n) { 45.57 + it * 0.0009 }
        val lon = DoubleArray(n) { 5.92 }
        val cum = FloatArray(n)
        for (i in 1 until n) cum[i] = cum[i - 1] + Geo.distanceM(lat[i - 1], lon[i - 1], lat[i], lon[i]).toFloat()
        CorridorPlan.build(lat, lon, cum)
    }

    private val tileJson = gzip("""{"tiles":["https://tiles.example/v1/{z}/{x}/{y}.pbf"],"maxzoom":14}""".toByteArray())

    /** A fake server: counts requests per URL and concurrency, can fail or answer 404. */
    /** Bytes that pass [TileCheck] as a whole PNG: signature, filler, IEND chunk. */
    private fun fakePng(size: Int) = ByteArray(size).also {
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).copyInto(it)
        "IEND".toByteArray().copyInto(it, size - 8)
    }

    @Test
    fun `damaged tiles are not stored and the run says so`() = runBlocking {
        val storage = TileStorage(Files.createTempDirectory("bad").toFile())
        val server = object : TileFetcher {
            override fun fetch(url: String): FetchResult =
                if (url == TileSources.OPENFREEMAP_TILEJSON) FetchResult.Ok(tileJson)
                else FetchResult.Ok(byteArrayOf(0x1f, 0x8b.toByte(), 8, 0, 1, 2, 3)) // a cut gzip / not a PNG
        }
        val outcome = CorridorDownloader(storage, server).run(plan)
        assertIs<DownloadOutcome.Failed>(outcome)
        assertTrue(plan.tiles.none { storage.has(it.key) })
    }

    @Test
    fun `tile check accepts whole tiles and rejects cut ones`() {
        val vec = TileKey(TileKey.Kind.Vector, 14, 1, 1)
        val dem = TileKey(TileKey.Kind.Terrain, 12, 1, 1)
        val gz = File("src/test/resources/tiles/omt-14-8505-5830.pbf.gz").readBytes()
        assertTrue(TileCheck.looksValid(vec, gz))
        assertFalse(TileCheck.looksValid(vec, gz.copyOf(gz.size / 2)))
        assertTrue(TileCheck.looksValid(vec, ByteArray(0)))
        assertTrue(TileCheck.looksValid(dem, fakePng(500)))
        assertFalse(TileCheck.looksValid(dem, fakePng(500).copyOf(300)))
        assertFalse(TileCheck.looksValid(dem, ByteArray(500)))
    }

    private inner class FakeServer(
        var failAfter: Int = Int.MAX_VALUE,
        val emptyEvery: Int = 0,
        val tileBytes: Int = 1_000,
    ) : TileFetcher {
        val requests = ConcurrentHashMap<String, AtomicInteger>()
        val inFlight = AtomicInteger()
        val maxInFlight = AtomicInteger()
        private val tilesServed = AtomicInteger()

        override fun fetch(url: String): FetchResult {
            requests.getOrPut(url) { AtomicInteger() }.incrementAndGet()
            if (url == TileSources.OPENFREEMAP_TILEJSON) return FetchResult.Ok(tileJson)
            val now = inFlight.incrementAndGet()
            maxInFlight.accumulateAndGet(now, ::maxOf)
            try {
                Thread.sleep(2)
                val n = tilesServed.incrementAndGet()
                if (n > failAfter) return FetchResult.Failed("java.net.SocketException: Network is unreachable")
                if (emptyEvery > 0 && n % emptyEvery == 0) return FetchResult.Empty
                return FetchResult.Ok(if ("terrarium" in url) fakePng(tileBytes) else ByteArray(tileBytes))
            } finally {
                inFlight.decrementAndGet()
            }
        }

        fun tileRequests() = requests.filterKeys { it != TileSources.OPENFREEMAP_TILEJSON }
    }

    @Test
    fun `downloads every tile once, from the TileJSON template, four at a time`() = runBlocking {
        val server = FakeServer(emptyEvery = 7)
        val outcome = CorridorDownloader(storage, server).run(plan)
        assertIs<DownloadOutcome.Complete>(outcome)
        assertTrue(plan.tiles.all { storage.has(it.key) })
        assertEquals(plan.tiles.size, server.tileRequests().size)
        assertTrue(server.tileRequests().values.all { it.get() == 1 })
        assertTrue(server.tileRequests().keys.filter { "example" in it }.all { it.startsWith("https://tiles.example/v1/") })
        assertTrue(server.tileRequests().keys.any { it.startsWith("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/12/") })
        assertTrue(server.maxInFlight.get() <= 4, "max in flight ${server.maxInFlight.get()}")
        // 404s are stored as empty markers, so the map still counts as ready.
        assertTrue(plan.tiles.any { storage.file(it.key).length() == 0L })
        assertEquals(plan.lengthM, plan.readyToM(storage::has))
    }

    @Test
    fun `stops at the tile cap and the next run continues without refetching`() = runBlocking {
        val server = FakeServer()
        val first = CorridorDownloader(storage, server, maxTiles = 20).run(plan)
        assertIs<DownloadOutcome.Capped>(first)
        assertEquals(20, server.tileRequests().size)
        assertEquals(plan.tiles[20].alongM, first.readyToM)

        val second = CorridorDownloader(storage, server).run(plan)
        assertIs<DownloadOutcome.Complete>(second)
        assertEquals(plan.tiles.size, server.tileRequests().size)
        assertTrue(server.tileRequests().values.all { it.get() == 1 })
        // The template is read again at each run.
        assertEquals(2, server.requests[TileSources.OPENFREEMAP_TILEJSON]!!.get())
    }

    @Test
    fun `stops at the byte cap`() = runBlocking {
        val server = FakeServer(tileBytes = 10_000)
        val outcome = CorridorDownloader(storage, server, maxBytes = 100_000).run(plan)
        assertIs<DownloadOutcome.Capped>(outcome)
        val stored = storage.bytes(plan.keys)
        // At most the requests already in flight when the cap is reached go over it.
        assertTrue(stored in 100_000L..140_000L, "stored=$stored")
    }

    @Test
    fun `a dropped connection stops the run, and the next run resumes`() = runBlocking {
        val server = FakeServer(failAfter = 30)
        val first = CorridorDownloader(storage, server).run(plan)
        assertIs<DownloadOutcome.Failed>(first)
        assertTrue(first.readyToM < plan.lengthM)
        assertTrue(server.tileRequests().size < 40, "kept going after the failure")
        assertTrue(dir.walk().none { it.name.endsWith(".part") })

        server.failAfter = Int.MAX_VALUE
        assertIs<DownloadOutcome.Complete>(CorridorDownloader(storage, server).run(plan))
        assertTrue(plan.tiles.all { storage.has(it.key) })
    }

    @Test
    fun `an unreadable TileJSON fails before any tile`() = runBlocking {
        val server = TileFetcher { FetchResult.Ok("<html>".toByteArray()) }
        assertIs<DownloadOutcome.Failed>(CorridorDownloader(storage, server).run(plan))
        assertTrue(dir.walk().none { it.isFile })
    }

    @Test
    fun `retainOnly keeps the listed tiles and drops the rest`() {
        val keep = TileKey(TileKey.Kind.Vector, 14, 1, 2)
        val drop = TileKey(TileKey.Kind.Terrain, 12, 3, 4)
        storage.write(keep, ByteArray(10))
        storage.write(drop, ByteArray(20))
        assertEquals(20L, storage.retainOnly(setOf(keep)))
        assertTrue(storage.has(keep))
        assertTrue(!storage.has(drop) && !File(dir, "dem").exists())
    }

    @Test
    fun `reads the template from a plain or gzipped TileJSON`() {
        val json = """{"tiles":["https://tiles.openfreemap.org/planet/20261122_124456_pt/{z}/{x}/{y}.pbf"]}"""
        val expected = "https://tiles.openfreemap.org/planet/20261122_124456_pt/{z}/{x}/{y}.pbf"
        assertEquals(expected, CorridorDownloader.vectorTemplate(json.toByteArray()))
        assertEquals(expected, CorridorDownloader.vectorTemplate(gzip(json.toByteArray())))
        assertEquals(null, CorridorDownloader.vectorTemplate("""{"tiles":["http://x/{z}"]}""".toByteArray()))
    }

    private fun gzip(bytes: ByteArray): ByteArray =
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()
}
