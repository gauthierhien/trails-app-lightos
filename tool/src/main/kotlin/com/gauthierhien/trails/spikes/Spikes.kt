package com.gauthierhien.trails.spikes

import com.gauthierhien.trails.track.Geo
import com.thelightphone.sdk.LightFileShare
import com.thelightphone.sdk.LightJob
import com.thelightphone.sdk.LightJobHandler
import com.thelightphone.sdk.LightJobResult
import com.thelightphone.sdk.callRemoteServiceMethod
import com.thelightphone.sdk.shared.LightServiceMethod
import com.thelightphone.sdk.shared.getOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Folder (under files/shared) the Tool Manager shows as "Spikes", where the log is written. */
const val SPIKES_DIR = "spikes"

/**
 * GAU-558 measurements on the Light Phone III. Temporary: lives on the spikes branch only.
 * Everything runs in a process-wide scope on purpose, so the log shows whether LightOS
 * freezes the process when the screen goes off.
 */
object Spikes {
    private const val UA = "Trails-LightOS/0.1 (spikes; github.com/gauthierhien)"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val time = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val lines = ArrayList<String>()
    private var fileShare: LightFileShare? = null
    private var fileName = "log.txt"

    private val _tail = MutableStateFlow<List<String>>(emptyList())
    val tail: StateFlow<List<String>> = _tail.asStateFlow()

    private val _gpsOn = MutableStateFlow(false)
    val gpsOn: StateFlow<Boolean> = _gpsOn.asStateFlow()
    private val _netOn = MutableStateFlow(false)
    val netOn: StateFlow<Boolean> = _netOn.asStateFlow()

    private var gpsJob: Job? = null
    private var netJob: Job? = null

    fun attach(share: LightFileShare) {
        if (fileShare != null) return
        fileShare = share
        fileName = "log-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"
        log("start")
    }

    @Synchronized
    fun log(message: String) {
        val line = "${time.format(Date())} $message"
        lines += line
        _tail.value = lines.takeLast(12).reversed()
        runCatching {
            fileShare?.writeStream("$SPIKES_DIR/$fileName") { it.write(lines.joinToString("\n", postfix = "\n").toByteArray()) }
        }
    }

    // GPS: lease renewed every 20 s, polled every 2 s, a line per new fix.
    fun toggleGps() {
        gpsJob?.let { it.cancel(); gpsJob = null; _gpsOn.value = false; log("gps stop"); return }
        _gpsOn.value = true
        log("gps start")
        gpsJob = scope.launch {
            val lease = launch {
                while (isActive) {
                    val r = callRemoteServiceMethod(LightServiceMethod.RequestLocationUpdates, Unit)
                    if (r.getOrNull() == null) log("gps lease failed: $r")
                    delay(20_000)
                }
            }
            var lastFix = 0L
            var lastLat = 0.0
            var lastLon = 0.0
            var lastPoll = System.currentTimeMillis()
            try {
                while (isActive) {
                    val now = System.currentTimeMillis()
                    if (now - lastPoll > 10_000) log("gps poll gap ${(now - lastPoll) / 1000}s")
                    lastPoll = now
                    val loc = callRemoteServiceMethod(LightServiceMethod.GetCurrentLocation, Unit).getOrNull()
                    val lat = loc?.latitude
                    val lon = loc?.longitude
                    val ts = loc?.timestampMs
                    if (lat != null && lon != null && ts != null && ts != lastFix) {
                        val moved = if (lastFix == 0L) 0.0 else Geo.distanceM(lastLat, lastLon, lat, lon)
                        val dt = if (lastFix == 0L) 0L else (ts - lastFix) / 1000
                        log(
                            "fix %.6f,%.6f acc=%.0fm age=%ds dt=%ds moved=%.0fm".format(
                                Locale.US, lat, lon, loc.accuracyMeters ?: -1.0, (now - ts) / 1000, dt, moved,
                            ),
                        )
                        lastFix = ts; lastLat = lat; lastLon = lon
                    }
                    delay(2_000)
                }
            } finally {
                lease.cancel()
                withContext(NonCancellable) {
                    callRemoteServiceMethod(LightServiceMethod.ReleaseLocationUpdates, Unit)
                }
            }
        }
    }

    // HTTPS to both tile hosts, one small request each.
    fun testHttps() = scope.launch {
        val tileJson = fetch("https://tiles.openfreemap.org/planet")
        val template = tileJson?.second?.let { Regex("\"(https://[^\"]+\\{z\\}[^\"]*)\"").find(it)?.groupValues?.get(1) }
        log("openfreemap tilejson: ${tileJson?.first ?: "failed"} template=$template")
        // Chambéry area, z14.
        template?.let { fetch(it.replace("{z}", "14").replace("{x}", "8461").replace("{y}", "5861"), text = false) }
        fetch("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/12/2115/1465.png", text = false)
    }

    // A HEAD request every 5 s, to see whether the process keeps running with the screen off.
    fun toggleNetLoop() {
        netJob?.let { it.cancel(); netJob = null; _netOn.value = false; log("net loop stop"); return }
        _netOn.value = true
        log("net loop start (app process)")
        netJob = scope.launch { netLoop("app", 10 * 60_000L) }
    }

    suspend fun netLoop(tag: String, durationMs: Long) {
        val end = System.currentTimeMillis() + durationMs
        var last = System.currentTimeMillis()
        while (System.currentTimeMillis() < end) {
            val now = System.currentTimeMillis()
            val gap = (now - last) / 1000
            last = now
            val code = runCatching {
                (URL("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/12/2115/1465.png").openConnection() as HttpURLConnection).run {
                    requestMethod = "HEAD"; connectTimeout = 10_000; readTimeout = 10_000
                    setRequestProperty("User-Agent", UA)
                    responseCode.also { disconnect() }
                }
            }.getOrElse { it.toString().take(80) }
            log("net[$tag] $code gap=${gap}s")
            delay(5_000)
        }
        log("net[$tag] done")
    }

    fun startJob(context: com.thelightphone.sdk.SealedLightContext) {
        val ok = com.thelightphone.sdk.LightWork.enqueue(context, "spikes-net")
        log("job enqueue: $ok")
    }

    private fun fetch(url: String, text: Boolean = true): Pair<Int, String?>? {
        val start = System.currentTimeMillis()
        return runCatching {
            (URL(url).openConnection() as HttpURLConnection).run {
                connectTimeout = 15_000; readTimeout = 15_000
                setRequestProperty("User-Agent", UA)
                val code = responseCode
                val bytes = (if (code < 400) inputStream else errorStream)?.use { it.readBytes() } ?: ByteArray(0)
                disconnect()
                log("GET ${url.take(70)} -> $code ${bytes.size} B ${System.currentTimeMillis() - start} ms")
                code to (if (text) String(bytes) else null)
            }
        }.getOrElse { log("GET ${url.take(70)} -> ${it.toString().take(120)}"); null }
    }
}

@LightJob("spikes-net")
val spikesNetJob: LightJobHandler = { ctx, _ ->
    Spikes.attach(ctx.fileShare)
    Spikes.log("job started")
    Spikes.netLoop("job", 5 * 60_000L)
    LightJobResult.Success(outputFilePath = null, message = null)
}
