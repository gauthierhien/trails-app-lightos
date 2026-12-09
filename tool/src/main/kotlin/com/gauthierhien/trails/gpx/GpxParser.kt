package com.gauthierhien.trails.gpx

data class GpxPoint(val lat: Double, val lon: Double, val ele: Double?)

data class GpxWaypoint(val lat: Double, val lon: Double, val ele: Double?, val name: String?)

/**
 * What Trails keeps from a GPX file: one line made of every track segment in file order
 * (or of the routes, when the file has no track), its waypoints and a display name.
 */
data class GpxDocument(
    val name: String?,
    val segments: List<List<GpxPoint>>,
    val waypoints: List<GpxWaypoint>,
) {
    val points: List<GpxPoint> get() = segments.flatten()
}

class GpxException(message: String) : Exception(message)

/**
 * Small, tolerant GPX reader written by hand: the platform XML parser can't run in JVM unit
 * tests, and GPX only needs elements, attributes and text. Namespaces prefixes are ignored.
 */
object GpxParser {

    fun parse(text: String): GpxDocument {
        val handler = Handler()
        XmlScanner(text, handler).run()
        return handler.result()
    }

    private class Handler : XmlScanner.Listener {
        private val stack = ArrayList<String>()
        private val trackSegments = ArrayList<MutableList<GpxPoint>>()
        private val routeSegments = ArrayList<MutableList<GpxPoint>>()
        private val waypoints = ArrayList<GpxWaypoint>()
        private var sawGpx = false
        private var metadataName: String? = null
        private var trackName: String? = null
        private var routeName: String? = null

        private var pointKind: String? = null
        private var lat = Double.NaN
        private var lon = Double.NaN
        private var ele: Double? = null
        private var pointName: String? = null
        private var text: StringBuilder? = null

        override fun start(name: String, attributes: Map<String, String>) {
            val parent = stack.lastOrNull()
            stack += name
            when (name) {
                "gpx" -> sawGpx = true
                "trkseg" -> trackSegments.add(ArrayList())
                "rte" -> routeSegments.add(ArrayList())
                "trkpt", "rtept", "wpt" -> {
                    pointKind = name
                    lat = attributes["lat"]?.trim()?.toDoubleOrNull() ?: Double.NaN
                    lon = attributes["lon"]?.trim()?.toDoubleOrNull() ?: Double.NaN
                    ele = null
                    pointName = null
                }
                "ele", "name" -> if (pointKind != null || parent in NAMED_PARENTS) text = StringBuilder()
            }
            if (name == "trkpt" && trackSegments.isEmpty()) trackSegments.add(ArrayList()) // trkpt outside trkseg
        }

        override fun text(chars: String) {
            text?.append(chars)
        }

        override fun end(name: String) {
            if (stack.lastOrNull() == name) stack.removeAt(stack.lastIndex)
            val parent = stack.lastOrNull()
            when (name) {
                "ele" -> {
                    if (pointKind != null) ele = text?.toString()?.trim()?.toDoubleOrNull()
                    text = null
                }
                "name" -> {
                    val value = text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    when {
                        pointKind != null -> pointName = value
                        parent == "metadata" -> metadataName = metadataName ?: value
                        parent == "trk" -> trackName = trackName ?: value
                        parent == "rte" -> routeName = routeName ?: value
                    }
                    text = null
                }
                "trkpt", "rtept", "wpt" -> {
                    if (pointKind == name && isValid(lat, lon)) {
                        when (name) {
                            "trkpt" -> trackSegments.last() += GpxPoint(lat, lon, ele)
                            "rtept" -> routeSegments.lastOrNull()?.add(GpxPoint(lat, lon, ele))
                            "wpt" -> waypoints += GpxWaypoint(lat, lon, ele, pointName)
                        }
                    }
                    pointKind = null
                }
            }
        }

        fun result(): GpxDocument {
            if (!sawGpx) throw GpxException("Not a GPX file")
            val tracks = trackSegments.filter { it.isNotEmpty() }
            val segments = tracks.ifEmpty { routeSegments.filter { it.isNotEmpty() } }
            if (segments.sumOf { it.size } < 2) throw GpxException("No track in this file")
            val name = if (tracks.isNotEmpty()) trackName ?: metadataName else routeName ?: metadataName
            return GpxDocument(name, segments, waypoints)
        }

        private fun isValid(lat: Double, lon: Double) =
            lat in -90.0..90.0 && lon in -180.0..180.0
    }

    private val NAMED_PARENTS = setOf("metadata", "trk", "rte")
}

/** Minimal streaming XML scanner: elements, attributes, text, CDATA, entities. */
internal class XmlScanner(private val s: String, private val listener: Listener) {
    interface Listener {
        fun start(name: String, attributes: Map<String, String>)
        fun text(chars: String)
        fun end(name: String)
    }

    private var i = 0

    fun run() {
        while (i < s.length) {
            val lt = s.indexOf('<', i)
            if (lt < 0) {
                emitText(s.substring(i))
                return
            }
            if (lt > i) emitText(s.substring(i, lt))
            i = lt
            when {
                s.startsWith("<!--", i) -> i = skipPast("-->")
                s.startsWith("<![CDATA[", i) -> {
                    val end = s.indexOf("]]>", i + 9)
                    if (end < 0) throw GpxException("Broken GPX file")
                    listener.text(s.substring(i + 9, end))
                    i = end + 3
                }
                s.startsWith("<?", i) -> i = skipPast("?>")
                s.startsWith("<!", i) -> i = skipPast(">")
                s.startsWith("</", i) -> {
                    val end = s.indexOf('>', i)
                    if (end < 0) throw GpxException("Broken GPX file")
                    listener.end(localName(s.substring(i + 2, end).trim()))
                    i = end + 1
                }
                else -> readStartTag()
            }
        }
    }

    private fun readStartTag() {
        i++ // '<'
        val nameStart = i
        while (i < s.length && !s[i].isWhitespace() && s[i] != '>' && s[i] != '/') i++
        val name = localName(s.substring(nameStart, i))
        val attributes = HashMap<String, String>(4)
        while (true) {
            while (i < s.length && s[i].isWhitespace()) i++
            if (i >= s.length) throw GpxException("Broken GPX file")
            when (s[i]) {
                '>' -> {
                    i++
                    listener.start(name, attributes)
                    return
                }
                '/' -> {
                    i = s.indexOf('>', i).takeIf { it >= 0 }?.plus(1) ?: throw GpxException("Broken GPX file")
                    listener.start(name, attributes)
                    listener.end(name)
                    return
                }
                else -> {
                    val keyStart = i
                    while (i < s.length && s[i] != '=' && !s[i].isWhitespace() && s[i] != '>') i++
                    val key = localName(s.substring(keyStart, i))
                    while (i < s.length && s[i].isWhitespace()) i++
                    if (i < s.length && s[i] == '=') {
                        i++
                        while (i < s.length && s[i].isWhitespace()) i++
                        val quote = s.getOrNull(i)
                        if (quote == '"' || quote == '\'') {
                            val end = s.indexOf(quote, i + 1)
                            if (end < 0) throw GpxException("Broken GPX file")
                            attributes[key] = decode(s.substring(i + 1, end))
                            i = end + 1
                        }
                    }
                }
            }
        }
    }

    private fun skipPast(marker: String): Int {
        val end = s.indexOf(marker, i)
        if (end < 0) throw GpxException("Broken GPX file")
        return end + marker.length
    }

    private fun emitText(raw: String) = listener.text(decode(raw))

    private fun localName(qName: String) = qName.substringAfter(':')

    private fun decode(raw: String): String {
        if ('&' !in raw) return raw
        val out = StringBuilder(raw.length)
        var j = 0
        while (j < raw.length) {
            val c = raw[j]
            val semi = if (c == '&') raw.indexOf(';', j) else -1
            if (semi > j && semi - j <= 10) {
                val entity = raw.substring(j + 1, semi)
                val decoded = when {
                    entity == "amp" -> "&"
                    entity == "lt" -> "<"
                    entity == "gt" -> ">"
                    entity == "quot" -> "\""
                    entity == "apos" -> "'"
                    entity.startsWith("#x") -> entity.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
                    entity.startsWith("#") -> entity.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) }
                    else -> null
                }
                if (decoded != null) {
                    out.append(decoded)
                    j = semi + 1
                    continue
                }
            }
            out.append(c)
            j++
        }
        return out.toString()
    }
}
