package com.gauthierhien.trails.store

import com.gauthierhien.trails.TRACKS_DIR
import com.gauthierhien.trails.gpx.GpxException
import com.gauthierhien.trails.gpx.GpxParser
import com.gauthierhien.trails.track.TrackProfile
import com.thelightphone.sdk.LightFileShare
import com.gauthierhien.trails.MapDownloads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

@Serializable
data class TrackEntry(
    /** File name inside [TRACKS_DIR]. */
    val file: String,
    val modifiedMs: Long,
    val id: String,
    val name: String,
    val distanceM: Double = 0.0,
    val gainM: Double = 0.0,
    val lossM: Double = 0.0,
    val hasElevation: Boolean = false,
    /** Elevation comes from the relief model, not the file: the D+ is shown as approximate. */
    val elevationEstimated: Boolean = false,
    val waypointCount: Int = 0,
    /** Estimated time: the file's own times when it has them, otherwise the standard pace. */
    val durationS: Double = 0.0,
    val timeFromFile: Boolean = false,
    /** Estimated time walking the track end to start (the file's own times only fit its direction). */
    val reverseDurationS: Double = 0.0,
    /** The user walks this track end to start. */
    val reversed: Boolean = false,
    /** Set when the file can't be used; the entry is then listed but can't be opened. */
    val error: String? = null,
) {
    /** D+ and time in the direction the user walks it. */
    val walkedGainM get() = if (reversed) lossM else gainM
    val walkedDurationS get() = if (reversed) reverseDurationS else durationS
}

/**
 * The tracks the user uploaded through the Tool Manager. The .gpx files are the source of truth;
 * the index (stats, names) and the simplified profiles are caches rebuilt from them, so deleting
 * a file in the Tool Manager removes the track at the next scan.
 */
class TrackStore private constructor(
    private val fileShare: LightFileShare,
    private val cacheDir: File,
) {
    @Serializable
    private data class Index(
        // No default equal to INDEX_VERSION: defaults aren't written, so an old index would read as current.
        val version: Int = 0,
        val tracks: List<TrackEntry> = emptyList(),
    )

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false; encodeDefaults = true }
    private val mutex = Mutex()
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _tracks = MutableStateFlow(loadIndex())
    val tracks: StateFlow<List<TrackEntry>> = _tracks.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    fun find(id: String): TrackEntry? = _tracks.value.firstOrNull { it.id == id }

    /** Brings the index in line with the files: parses new or changed ones, drops removed ones. */
    suspend fun scan() = mutex.withLock {
        withContext(Dispatchers.IO) {
            _scanning.value = true
            try {
                val files = fileShare.list(TRACKS_DIR)
                    .filter { it.isFile && !it.name.startsWith(".") }
                val known = _tracks.value.associateBy { it.file }
                val next = files.map { f ->
                    val modified = f.lastModified.toEpochMilliseconds()
                    known[f.name]?.takeIf { it.modifiedMs == modified } ?: import(f.name, modified)
                }.sortedWith(compareBy<TrackEntry> { it.error != null }.thenByDescending { it.modifiedMs }.thenBy { it.name.lowercase() })

                val liveIds = next.mapTo(HashSet()) { it.id }
                cacheDir.listFiles()?.forEach { if (it.nameWithoutExtension !in liveIds) it.delete() }
                val removed = _tracks.value.any { it.id !in liveIds }
                if (next != _tracks.value) saveIndex(next)
                _tracks.value = next
                // Tiles only the removed tracks used go too; in the background, as it waits for any download.
                if (removed) background.launch { MapDownloads.prune(this@TrackStore, cacheDir.parentFile!!) }
            } finally {
                _scanning.value = false
            }
        }
    }

    /** Remembers which way the user walks track [id]. */
    suspend fun setReversed(id: String, reversed: Boolean) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val next = _tracks.value.map { if (it.id == id) it.copy(reversed = reversed) else it }
            if (next != _tracks.value) {
                saveIndex(next)
                _tracks.value = next
            }
        }
    }

    /**
     * For a file without elevation, takes it from the downloaded relief: D+, D- and estimated
     * times are recomputed. Does nothing when the file has elevation or the relief isn't all there.
     */
    suspend fun estimateElevation(id: String, elevationAt: (Double, Double) -> Float?) {
        val profile = profile(id) ?: return
        if (profile.hasElevation) return
        val estimated = withContext(Dispatchers.Default) { profile.withModelElevation(elevationAt) } ?: return
        mutex.withLock {
            withContext(Dispatchers.IO) {
                writeCache(id, estimated)
                val next = _tracks.value.map {
                    if (it.id != id) it else it.copy(
                        gainM = estimated.gainM.toDouble(),
                        lossM = estimated.lossM.toDouble(),
                        hasElevation = true,
                        elevationEstimated = true,
                        durationS = estimated.durationS,
                        reverseDurationS = estimated.remainingTimeS(estimated.size - 1, reversed = true),
                    )
                }
                saveIndex(next)
                _tracks.value = next
            }
        }
    }

    /** Deletes the .gpx file (also from the Tool Manager) and its caches. */
    suspend fun delete(id: String) {
        val entry = find(id) ?: return
        withContext(Dispatchers.IO) { fileShare.delete("$TRACKS_DIR/${entry.file}") }
        scan()
    }

    /** The simplified track, from the cache, rebuilt from the .gpx if the cache is missing. */
    suspend fun profile(id: String): TrackProfile? = withContext(Dispatchers.IO) {
        val entry = find(id) ?: return@withContext null
        cacheFile(id).takeIf { it.exists() }?.inputStream()?.use { TrackProfile.read(it) }
            ?: runCatching { parseProfile(entry.file) }.getOrNull()?.also { writeCache(id, it) }
    }

    private fun import(file: String, modifiedMs: Long): TrackEntry {
        val id = idFor(file, modifiedMs)
        val fallbackName = file.substringBeforeLast('.').replace('_', ' ').trim().ifEmpty { file }
        if (!file.endsWith(".gpx", ignoreCase = true)) {
            return TrackEntry(file, modifiedMs, id, fallbackName, error = "Not a .gpx file")
        }
        return try {
            val doc = fileShare.readStream("$TRACKS_DIR/$file") { it.reader().readText() }
                ?.let(GpxParser::parse) ?: throw GpxException("Can't read this file")
            val profile = TrackProfile.from(doc)
            writeCache(id, profile)
            TrackEntry(
                file = file,
                modifiedMs = modifiedMs,
                id = id,
                name = doc.name ?: fallbackName,
                distanceM = profile.distanceM.toDouble(),
                gainM = profile.gainM.toDouble(),
                lossM = profile.lossM.toDouble(),
                hasElevation = profile.hasElevation,
                waypointCount = profile.waypoints.size,
                durationS = profile.durationS,
                timeFromFile = profile.timeFromFile,
                reverseDurationS = profile.remainingTimeS(profile.size - 1, reversed = true),
            )
        } catch (e: GpxException) {
            TrackEntry(file, modifiedMs, id, fallbackName, error = e.message)
        } catch (e: OutOfMemoryError) {
            TrackEntry(file, modifiedMs, id, fallbackName, error = "File too large")
        } catch (e: Exception) {
            TrackEntry(file, modifiedMs, id, fallbackName, error = "Can't read this file")
        }
    }

    private fun parseProfile(file: String): TrackProfile? =
        fileShare.readStream("$TRACKS_DIR/$file") { it.reader().readText() }
            ?.let(GpxParser::parse)?.let(TrackProfile::from)

    private fun cacheFile(id: String) = File(cacheDir, "$id.trk")

    private fun writeCache(id: String, profile: TrackProfile) {
        cacheDir.mkdirs()
        val tmp = File(cacheDir, "$id.tmp")
        tmp.outputStream().use { profile.write(it) }
        tmp.renameTo(cacheFile(id))
    }

    private fun loadIndex(): List<TrackEntry> =
        runCatching {
            // An index from an older version lacks stats: drop it, the next scan rebuilds it.
            fileShare.read(INDEX) { json.decodeFromString<Index>(it.readText()) }
                ?.takeIf { it.version == INDEX_VERSION }?.tracks
        }.getOrNull().orEmpty()

    private fun saveIndex(tracks: List<TrackEntry>) {
        fileShare.writeStream(INDEX) { out ->
            out.write(json.encodeToString(Index.serializer(), Index(INDEX_VERSION, tracks)).toByteArray())
        }
    }

    companion object {
        private const val INDEX = "trails/index.json"
        private const val INDEX_VERSION = 3

        @Volatile private var instance: TrackStore? = null

        fun get(fileShare: LightFileShare, filesDir: File): TrackStore =
            instance ?: synchronized(this) {
                instance ?: TrackStore(fileShare, File(filesDir, "tracks-cache")).also { instance = it }
            }

        fun idFor(file: String, modifiedMs: Long): String {
            val digest = MessageDigest.getInstance("SHA-1").digest("$file:$modifiedMs".toByteArray())
            return digest.take(6).joinToString("") { "%02x".format(it) }
        }
    }
}
