package com.gauthierhien.trails

import kotlin.test.Test
import kotlin.test.assertEquals

class FormatTest {
    @Test
    fun formats() {
        assertEquals("850 m", Format.distance(847.0))
        assertEquals("42.3 km", Format.distance(42_340.0))
        assertEquals("142 km", Format.distance(141_600.0))
        assertEquals("1,250 m", Format.elevation(1_249.6))
        assertEquals("42.3 km · 1,250 m D+", Format.summary(42_340.0, 1_250.0, true))
        assertEquals("42.3 km", Format.summary(42_340.0, 0.0, false))
        assertEquals("34.9 km · 1,319 m D+ · 9h11", Format.summary(34_900.0, 1_319.0, true, 33_060.0))
        assertEquals("45 min", Format.duration(2_700.0))
        assertEquals("1h05", Format.duration(3_900.0))
    }
}
