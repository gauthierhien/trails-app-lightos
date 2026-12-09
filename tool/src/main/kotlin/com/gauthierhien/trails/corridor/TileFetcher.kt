package com.gauthierhien.trails.corridor

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

sealed interface FetchResult {
    /** [bytes] as sent by the server: gzip for vector tiles, which is what we store. */
    class Ok(val bytes: ByteArray) : FetchResult
    /** The server has no tile here (404 or 204): stored as an empty marker. */
    object Empty : FetchResult
    /** Anything else: rate limited, server error, network gone. The run stops. */
    class Failed(val reason: String) : FetchResult
}

fun interface TileFetcher {
    /** Blocking; called from up to [TileSources.PARALLEL_REQUESTS] threads at once. */
    fun fetch(url: String): FetchResult
}

/** Plain `HttpURLConnection`, no client library. */
class HttpTileFetcher(private val timeoutMs: Int = 20_000) : TileFetcher {
    override fun fetch(url: String): FetchResult {
        val conn = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: IOException) {
            return FetchResult.Failed(e.toString())
        }
        return try {
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("User-Agent", TileSources.USER_AGENT)
            // Set by hand so the platform doesn't unzip: gzip bytes are stored as they come and
            // the transfer we count is the real one.
            conn.setRequestProperty("Accept-Encoding", "gzip")
            when (val code = conn.responseCode) {
                200 -> FetchResult.Ok(conn.inputStream.use { it.readBytes() })
                204, 404 -> FetchResult.Empty
                else -> FetchResult.Failed("HTTP $code")
            }
        } catch (e: IOException) {
            FetchResult.Failed(e.toString())
        } finally {
            conn.disconnect()
        }
    }
}
