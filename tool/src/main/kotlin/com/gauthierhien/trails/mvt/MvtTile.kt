package com.gauthierhien.trails.mvt

import java.util.zip.GZIPInputStream

/**
 * A decoded Mapbox Vector Tile, keeping only the layers asked for. Coordinates stay in tile
 * units (0 until [MvtLayer.extent], a little beyond for the buffer).
 */
class MvtTile(val layers: Map<String, MvtLayer>) {
    operator fun get(name: String) = layers[name]

    companion object {
        /** Layers Trails draws, from the OpenMapTiles schema. */
        val TRAILS_LAYERS = setOf("transportation", "water", "waterway", "place", "mountain_peak", "building", "transportation_name")

        /** [bytes] as stored: gzip (OpenFreeMap) or plain. Empty bytes = empty tile. */
        fun decode(bytes: ByteArray, keep: Set<String> = TRAILS_LAYERS): MvtTile {
            if (bytes.isEmpty()) return MvtTile(emptyMap())
            val raw = if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
                GZIPInputStream(bytes.inputStream()).use { it.readBytes() }
            } else bytes
            val pbf = Pbf(raw)
            val layers = HashMap<String, MvtLayer>()
            while (pbf.hasMore) {
                val (field, wire) = pbf.tag()
                if (field == 3 && wire == 2) {
                    readLayer(pbf.bytes(), keep)?.let { layers[it.name] = it }
                } else pbf.skip(wire)
            }
            return MvtTile(layers)
        }

        private fun readLayer(pbf: Pbf, keep: Set<String>): MvtLayer? {
            // The name usually comes first; read it before decoding anything else.
            var name: String? = null
            var extent = 4096
            val keys = ArrayList<String>()
            val values = ArrayList<Any?>()
            val rawFeatures = ArrayList<Pbf>()
            while (pbf.hasMore) {
                val (field, wire) = pbf.tag()
                when {
                    field == 1 && wire == 2 -> {
                        name = pbf.string()
                        if (name !in keep) return null
                    }
                    field == 2 && wire == 2 -> rawFeatures.add(pbf.bytes())
                    field == 3 && wire == 2 -> keys.add(pbf.string())
                    field == 4 && wire == 2 -> values.add(readValue(pbf.bytes()))
                    field == 5 && wire == 0 -> extent = pbf.varint().toInt()
                    else -> pbf.skip(wire)
                }
            }
            if (name == null || name !in keep) return null
            return MvtLayer(name, extent, rawFeatures.map { readFeature(it, keys, values) })
        }

        private fun readValue(pbf: Pbf): Any? {
            var v: Any? = null
            while (pbf.hasMore) {
                val (field, wire) = pbf.tag()
                v = when (field) {
                    1 -> pbf.string()
                    2 -> java.lang.Float.intBitsToFloat(pbf.fixed32()).toDouble()
                    3 -> java.lang.Double.longBitsToDouble(pbf.fixed64())
                    4, 5 -> pbf.varint()
                    6 -> pbf.varint().let { (it ushr 1) xor -(it and 1) }
                    7 -> pbf.varint() != 0L
                    else -> { pbf.skip(wire); v }
                }
            }
            return v
        }

        private fun readFeature(pbf: Pbf, keys: List<String>, values: List<Any?>): MvtFeature {
            var type = MvtFeature.Type.Unknown
            var tags = IntArray(0)
            var geometry = IntArray(0)
            while (pbf.hasMore) {
                val (field, wire) = pbf.tag()
                when {
                    field == 2 && wire == 2 -> tags = pbf.packedUInts()
                    field == 3 && wire == 0 -> type = when (pbf.varint().toInt()) {
                        1 -> MvtFeature.Type.Point
                        2 -> MvtFeature.Type.Line
                        3 -> MvtFeature.Type.Polygon
                        else -> MvtFeature.Type.Unknown
                    }
                    field == 4 && wire == 2 -> geometry = pbf.packedUInts()
                    else -> pbf.skip(wire)
                }
            }
            val props = HashMap<String, Any?>(tags.size / 2)
            var i = 0
            while (i + 1 < tags.size) {
                val k = keys.getOrNull(tags[i]); val v = values.getOrNull(tags[i + 1])
                if (k != null) props[k] = v
                i += 2
            }
            return MvtFeature(type, props, decodeGeometry(geometry))
        }

        /** Commands to parts: each part is x0,y0,x1,y1… in tile units; polygon rings are closed implicitly. */
        internal fun decodeGeometry(cmds: IntArray): List<IntArray> {
            val parts = ArrayList<IntArray>()
            var cur = IntArray(8)
            var n = 0
            var x = 0
            var y = 0
            var i = 0
            fun flush() { if (n > 0) parts.add(cur.copyOf(n)); n = 0 }
            while (i < cmds.size) {
                val cmd = cmds[i] and 7
                val count = cmds[i] ushr 3
                i++
                when (cmd) {
                    1, 2 -> repeat(count) {
                        if (i + 1 >= cmds.size) return parts.also { flush() } // truncated geometry
                        if (cmd == 1) flush()
                        x += zigzag(cmds[i]); y += zigzag(cmds[i + 1]); i += 2
                        if (n + 2 > cur.size) cur = cur.copyOf(cur.size * 2)
                        cur[n++] = x; cur[n++] = y
                    }
                    7 -> {}
                    else -> return parts.also { flush() }
                }
            }
            flush()
            return parts
        }

        private fun zigzag(v: Int) = (v ushr 1) xor -(v and 1)
    }
}

class MvtLayer(val name: String, val extent: Int, val features: List<MvtFeature>)

class MvtFeature(val type: Type, val props: Map<String, Any?>, val parts: List<IntArray>) {
    enum class Type { Unknown, Point, Line, Polygon }

    fun string(key: String) = props[key] as? String
    fun number(key: String) = (props[key] as? Number)?.toDouble()
}
