package com.gauthierhien.trails.corridor

import java.util.zip.GZIPInputStream

/**
 * Cheap checks that a fetched tile is whole before it's stored: a stored tile counts as
 * downloaded, so a damaged one would leave a hole in the map that no download refills.
 */
object TileCheck {
    private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    fun looksValid(key: TileKey, bytes: ByteArray): Boolean = when {
        bytes.isEmpty() -> true // the server's "nothing here"
        key.kind == TileKey.Kind.Terrain -> bytes.size > PNG.size && PNG.indices.all { bytes[it] == PNG[it] } && hasPngEnd(bytes)
        isGzip(bytes) -> runCatching { GZIPInputStream(bytes.inputStream()).use { it.readBytes() } }.isSuccess
        else -> true
    }

    private fun isGzip(b: ByteArray) = b.size >= 2 && b[0] == 0x1f.toByte() && b[1] == 0x8b.toByte()

    /** A PNG ends with an IEND chunk: a cut download doesn't. */
    private fun hasPngEnd(b: ByteArray): Boolean {
        if (b.size < 12) return false
        val s = b.size - 8
        return b[s] == 'I'.code.toByte() && b[s + 1] == 'E'.code.toByte() && b[s + 2] == 'N'.code.toByte() && b[s + 3] == 'D'.code.toByte()
    }
}
