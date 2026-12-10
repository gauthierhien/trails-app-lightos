package com.gauthierhien.trails.mvt

/** Minimal protobuf reader: just what Mapbox Vector Tiles use. */
internal class Pbf(private val buf: ByteArray, var pos: Int = 0, private val end: Int = buf.size) {
    val hasMore get() = pos < end

    fun varint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            if (pos >= end) throw MvtException("Truncated varint")
            val b = buf[pos++].toInt()
            result = result or ((b and 0x7f).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
            if (shift > 63) throw MvtException("Varint too long")
        }
    }

    /** Field number and wire type of the next field. */
    fun tag(): Pair<Int, Int> = varint().let { (it ushr 3).toInt() to (it and 7).toInt() }

    fun bytes(): Pbf {
        val len = varint().toInt()
        if (len < 0 || pos + len > end) throw MvtException("Bad length")
        return Pbf(buf, pos, pos + len).also { pos += len }
    }

    fun string(): String {
        val len = varint().toInt()
        if (len < 0 || pos + len > end) throw MvtException("Bad length")
        return String(buf, pos, len, Charsets.UTF_8).also { pos += len }
    }

    fun fixed32(): Int {
        if (pos + 4 > end) throw MvtException("Truncated")
        var v = 0
        for (i in 0 until 4) v = v or ((buf[pos + i].toInt() and 0xff) shl (8 * i))
        pos += 4
        return v
    }

    fun fixed64(): Long {
        if (pos + 8 > end) throw MvtException("Truncated")
        var v = 0L
        for (i in 0 until 8) v = v or ((buf[pos + i].toLong() and 0xff) shl (8 * i))
        pos += 8
        return v
    }

    fun packedUInts(): IntArray {
        val sub = bytes()
        var out = IntArray(16)
        var n = 0
        while (sub.hasMore) {
            if (n == out.size) out = out.copyOf(n * 2)
            out[n++] = sub.varint().toInt()
        }
        return out.copyOf(n)
    }

    fun skip(wireType: Int) {
        when (wireType) {
            0 -> varint()
            1 -> pos += 8
            2 -> pos += varint().toInt()
            5 -> pos += 4
            else -> throw MvtException("Unknown wire type $wireType")
        }
        if (pos > end) throw MvtException("Truncated")
    }
}

class MvtException(message: String) : Exception(message)
