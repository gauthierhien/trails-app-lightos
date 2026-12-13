package com.gauthierhien.trails.corridor

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream

data class DownloadProgress(
    /** Tiles still missing when the run started, and how many of those are now on the phone. */
    val toFetch: Int,
    val fetched: Int,
    val bytes: Long,
)

sealed interface DownloadOutcome {
    /** Every tile of the plan is on the phone. */
    object Complete : DownloadOutcome
    /** The per-download cap was reached; a new user-started download continues from here. */
    class Capped(val readyToM: Double) : DownloadOutcome
    class Failed(val reason: String, val readyToM: Double) : DownloadOutcome
}

/** Serialises downloads and tile cleanup, which both touch [TileStorage]. */
val tileMutex = Mutex()

/**
 * Fetches the missing tiles of a [CorridorPlan] in plan order, at most
 * [TileSources.PARALLEL_REQUESTS] at a time, and stops at the per-download caps. Nothing is
 * retried on its own: after a failure or a cap, the user starts the next run.
 */
class CorridorDownloader(
    private val storage: TileStorage,
    private val fetcher: TileFetcher,
    private val maxTiles: Int = TileSources.MAX_TILES_PER_RUN,
    private val maxBytes: Long = TileSources.MAX_BYTES_PER_RUN,
    private val parallel: Int = TileSources.PARALLEL_REQUESTS,
    private val validate: (TileKey, ByteArray) -> Boolean = TileCheck::looksValid,
) {
    suspend fun run(plan: CorridorPlan, onProgress: (DownloadProgress) -> Unit = {}): DownloadOutcome =
        tileMutex.withLock {
            withContext(Dispatchers.IO) { runLocked(plan, onProgress) }
        }

    private suspend fun runLocked(plan: CorridorPlan, onProgress: (DownloadProgress) -> Unit): DownloadOutcome {
        val missing = plan.tiles.filter { !storage.has(it.key) }
        if (missing.isEmpty()) return DownloadOutcome.Complete

        val vectorTemplate = if (missing.any { it.key.kind == TileKey.Kind.Vector }) {
            when (val r = fetcher.fetch(TileSources.OPENFREEMAP_TILEJSON)) {
                is FetchResult.Ok -> vectorTemplate(r.bytes)
                    ?: return DownloadOutcome.Failed("Unexpected map server answer", plan.readyToM(storage::has))
                else -> return DownloadOutcome.Failed(reason(r), plan.readyToM(storage::has))
            }
        } else null

        val fetched = AtomicInteger()
        val bytes = AtomicLong()
        val failure = AtomicReference<String?>(null)
        var started = 0
        var capped = false
        onProgress(DownloadProgress(missing.size, 0, 0))

        coroutineScope {
            val slots = Semaphore(parallel)
            for (tile in missing) {
                slots.acquire()
                ensureActive()
                if (failure.get() != null) { slots.release(); break }
                // Each run stays under the caps, counting what's already in flight.
                if (started >= maxTiles || bytes.get() >= maxBytes) { capped = true; slots.release(); break }
                started++
                launch {
                    try {
                        val template = if (tile.key.kind == TileKey.Kind.Vector) vectorTemplate!! else TileSources.TERRAIN_TEMPLATE
                        when (val r = fetcher.fetch(TileSources.url(template, tile.key))) {
                            is FetchResult.Ok -> if (validate(tile.key, r.bytes)) {
                                storage.write(tile.key, r.bytes)
                                bytes.addAndGet(r.bytes.size.toLong())
                            } else {
                                failure.compareAndSet(null, "Damaged tile from the map server")
                            }
                            FetchResult.Empty -> storage.write(tile.key, ByteArray(0))
                            is FetchResult.Failed -> failure.compareAndSet(null, r.reason)
                        }
                        if (storage.has(tile.key)) {
                            onProgress(DownloadProgress(missing.size, fetched.incrementAndGet(), bytes.get()))
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failure.compareAndSet(null, e.toString())
                    } finally {
                        slots.release()
                    }
                }
            }
        }

        val ready = plan.readyToM(storage::has)
        failure.get()?.let { return DownloadOutcome.Failed(it, ready) }
        return if (capped || missing.any { !storage.has(it.key) }) DownloadOutcome.Capped(ready) else DownloadOutcome.Complete
    }

    private fun reason(r: FetchResult) = (r as? FetchResult.Failed)?.reason ?: "No answer from the map server"

    companion object {
        /** The `{z}/{x}/{y}` template from OpenFreeMap's TileJSON, gzipped or not. */
        fun vectorTemplate(body: ByteArray): String? = runCatching {
            val text = if (body.size > 2 && body[0] == 0x1f.toByte() && body[1] == 0x8b.toByte()) {
                GZIPInputStream(body.inputStream()).use { it.readBytes() }.decodeToString()
            } else body.decodeToString()
            Json.parseToJsonElement(text).jsonObject["tiles"]!!.jsonArray[0].jsonPrimitive.content
                .takeIf { it.startsWith("https://") && "{z}" in it && "{x}" in it && "{y}" in it }
        }.getOrNull()
    }
}
