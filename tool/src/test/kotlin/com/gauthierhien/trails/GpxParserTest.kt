package com.gauthierhien.trails

import com.gauthierhien.trails.gpx.GpxException
import com.gauthierhien.trails.gpx.GpxParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class GpxParserTest {

    @Test
    fun readsTrackSegmentsElevationAndName() {
        val doc = GpxParser.parse(
            """<?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1" creator="test" xmlns="http://www.topografix.com/GPX/1/1">
              <metadata><name>Metadata name</name></metadata>
              <!-- a comment with <trkpt lat="0" lon="0"> inside -->
              <wpt lat="45.1" lon="6.1"><ele>2000</ele><name>Refuge &amp; source</name></wpt>
              <trk><name><![CDATA[Col du Lac]]></name>
                <trkseg>
                  <trkpt lat="45.0" lon="6.0"><ele>1000.5</ele><time>2026-01-01T00:00:00Z</time></trkpt>
                  <trkpt lat='45.001' lon='6.0'><ele>1010</ele></trkpt>
                </trkseg>
                <trkseg>
                  <trkpt lat="45.002" lon="6.0"/>
                </trkseg>
              </trk>
            </gpx>""",
        )
        assertEquals("Col du Lac", doc.name)
        assertEquals(2, doc.segments.size)
        assertEquals(3, doc.points.size)
        assertEquals(1000.5, doc.points[0].ele)
        assertNull(doc.points[2].ele)
        assertEquals("Refuge & source", doc.waypoints.single().name)
    }

    @Test
    fun fallsBackToRoutesAndPrefixedNames() {
        val doc = GpxParser.parse(
            """<gpx:gpx xmlns:gpx="http://www.topografix.com/GPX/1/0">
              <gpx:rte><gpx:name>Route</gpx:name>
                <gpx:rtept lat="1" lon="2"/><gpx:rtept lat="1.01" lon="2"/>
              </gpx:rte></gpx:gpx>""",
        )
        assertEquals("Route", doc.name)
        assertEquals(2, doc.points.size)
    }

    @Test
    fun skipsInvalidPoints() {
        val doc = GpxParser.parse(
            """<gpx><trk><trkseg>
              <trkpt lat="91" lon="0"/><trkpt lat="x" lon="0"/>
              <trkpt lat="10" lon="10"/><trkpt lat="10.1" lon="10"/>
            </trkseg></trk></gpx>""",
        )
        assertEquals(2, doc.points.size)
    }

    @Test
    fun rejectsNonGpxAndEmptyAndBrokenFiles() {
        assertFailsWith<GpxException> { GpxParser.parse("<kml><Document/></kml>") }
        assertFailsWith<GpxException> { GpxParser.parse("<gpx><trk><trkseg/></trk></gpx>") }
        assertFailsWith<GpxException> { GpxParser.parse("<gpx><trk><trkseg><trkpt lat=\"1\" lon=") }
        assertFailsWith<GpxException> { GpxParser.parse("not xml at all") }
    }
}
