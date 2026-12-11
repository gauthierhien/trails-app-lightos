package com.gauthierhien.trails

import com.gauthierhien.trails.dem.DemSource
import com.gauthierhien.trails.corridor.CorridorDownloader
import com.gauthierhien.trails.corridor.CorridorPlan
import com.gauthierhien.trails.corridor.DownloadOutcome
import com.gauthierhien.trails.corridor.DownloadProgress
import com.gauthierhien.trails.corridor.HttpTileFetcher
import com.gauthierhien.trails.corridor.PlannedTile
import com.gauthierhien.trails.corridor.TileKey
import com.gauthierhien.trails.corridor.TileStorage
import com.gauthierhien.trails.corridor.tileMutex
import com.gauthierhien.trails.store.TrackStore
import com.gauthierhien.trails.track.TrackProfile
import com.thelightphone.sdk.LightJob
import com.thelightphone.sdk.LightJobHandler
import com.thelightphone.sdk.LightJobResult
import com.thelightphone.sdk.LightWork
import com.thelightphone.sdk.SealedLightContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** What is on the phone for one track's map. */
class Coverage(val plan: CorridorPlan, val missing: List<PlannedTile>, val readyToM: Double, val storedBytes: Long) {
    val complete get() = missing.isEmpty()
    /** Tiles and estimated bytes of the next download, which stops at the per-download cap. */
    val nextTiles get() = minOf(missing.size, com.gauthierhien.trails.corridor.TileSources.MAX_TILES_PER_RUN)
    val nextBytesEstimate get() = plan.estimateBytes(missing.take(nextTiles))
}

/**
 * Offline map downloads. A download is always started by the user (OpenFreeMap terms) and runs in
 * a [LightJob]: the spikes showed LightOS freezes the process when the screen turns off, unless a
 * job is running. The job never returns Retry, since a retry would be a download nobody started.
 */
object MapDownloads {
    const val JOB = "trails-map-download"

    sealed interface State {
        object Idle : State
        class Running(val trackId: String, val progress: DownloadProgress?) : State
        class Finished(val trackId: String, val outcome: DownloadOutcome) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val plans = ConcurrentHashMap<String, CorridorPlan>()

    fun storage(filesDir: File) = TileStorage(File(filesDir, "tiles"))

    fun plan(trackId: String, profile: TrackProfile): CorridorPlan =
        plans.getOrPut(trackId) { CorridorPlan.build(profile.lat, profile.lon, profile.cumDistM) }

    suspend fun coverage(store: TrackStore, filesDir: File, trackId: String): Coverage? = withContext(Dispatchers.IO) {
        val profile = store.profile(trackId) ?: return@withContext null
        val plan = plan(trackId, profile)
        val storage = storage(filesDir)
        val missing = plan.tiles.filter { !storage.has(it.key) }
        Coverage(plan, missing, plan.readyToM(storage::has), storage.bytes(plan.keys))
    }

    fun start(context: SealedLightContext, trackId: String) {
        stoppedByUser = false
        _state.value = State.Running(trackId, null)
        if (!LightWork.enqueue(context, JOB, mapOf(INPUT_TRACK to trackId))) {
            _state.value = State.Finished(trackId, DownloadOutcome.Failed("Download job not registered", 0.0))
        }
    }

    @Volatile private var stoppedByUser = false

    fun stop(context: SealedLightContext) {
        stoppedByUser = true
        LightWork.cancel(context, JOB)
        _state.value = State.Idle
    }

    /** Deletes the tiles only [trackId] uses; tiles shared with other tracks stay. */
    suspend fun removeMap(store: TrackStore, filesDir: File, trackId: String) =
        retainTilesOf(store, filesDir, store.tracks.value.map { it.id }.filter { it != trackId })

    /** Deletes every downloaded map. They can be downloaded again from each track. */
    suspend fun clearAll(filesDir: File) {
        tileMutex.withLock { withContext(Dispatchers.IO) { storage(filesDir).retainOnly(emptySet()) } }
        com.gauthierhien.trails.render.MapTiles.reset()
    }

    /** After tracks were deleted: keeps only the tiles the remaining tracks use. */
    suspend fun prune(store: TrackStore, filesDir: File) =
        retainTilesOf(store, filesDir, store.tracks.value.filter { it.error == null }.map { it.id })

    private suspend fun retainTilesOf(store: TrackStore, filesDir: File, ids: List<String>) {
        plans.keys.retainAll(store.tracks.value.map { it.id }.toSet())
        val keep = HashSet<TileKey>()
        for (id in ids) {
            // A track we can't read must not cost the other tracks their maps: keep everything.
            val profile = store.profile(id) ?: return
            keep += plan(id, profile).keys
        }
        tileMutex.withLock { withContext(Dispatchers.IO) { storage(filesDir).retainOnly(keep) } }
    }

    internal suspend fun runJob(context: SealedLightContext, trackId: String): LightJobResult {
        val store = TrackStore.get(context.fileShare, context.filesDir)
        _state.value = State.Running(trackId, null)
        try {
            val profile = store.profile(trackId) ?: throw IllegalStateException("Track not found")
            val outcome = CorridorDownloader(storage(context.filesDir), HttpTileFetcher())
                .run(plan(trackId, profile)) { _state.value = State.Running(trackId, it) }
            if (outcome is DownloadOutcome.Complete) {
                store.estimateElevation(trackId, DemSource(storage(context.filesDir))::elevation)
            }
            _state.value = State.Finished(trackId, outcome)
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (!stoppedByUser) _state.value = State.Finished(trackId, DownloadOutcome.Failed("Stopped by the system ($e)", 0.0))
            throw e
        } catch (e: Throwable) {
            // Shown on the Download screen: the job has no other way to tell the user.
            _state.value = State.Finished(trackId, DownloadOutcome.Failed(e.toString(), 0.0))
            return LightJobResult.Error(e.toString())
        } finally {
            if ((_state.value as? State.Running)?.trackId == trackId) _state.value = State.Idle
        }
        return LightJobResult.Success(outputFilePath = null, message = null)
    }

    private const val INPUT_TRACK = "track"

    /**
     * Light SDK 0.4.2 hands job input over as "key=value" (`Data.toStringMap` stringifies the
     * map entry, not its value), so strip the prefix; this still works once that's fixed.
     */
    internal fun trackIdOf(input: Map<String, String>) = input[INPUT_TRACK]?.removePrefix("$INPUT_TRACK=")
}

@LightJob(MapDownloads.JOB)
val mapDownloadJob: LightJobHandler = { context, input ->
    val id = MapDownloads.trackIdOf(input)
    if (id == null) LightJobResult.Error("No track") else MapDownloads.runJob(context, id)
}
