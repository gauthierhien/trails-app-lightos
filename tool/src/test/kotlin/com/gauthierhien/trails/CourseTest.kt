package com.gauthierhien.trails

import com.gauthierhien.trails.follow.Course
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CourseTest {
    @Test
    fun `bearings point the right way`() {
        assertEquals(0.0, Course.bearing(45.0, 6.0, 45.01, 6.0), 1e-6)
        assertEquals(90.0, Math.toDegrees(Course.bearing(45.0, 6.0, 45.0, 6.01)), 0.01)
        assertEquals(-90.0, Math.toDegrees(Course.bearing(45.0, 6.0, 45.0, 5.99)), 0.01)
    }

    @Test
    fun `a direction only after moving far enough, and kept when standing`() {
        val c = Course(25.0)
        assertNull(c.update(45.0, 6.0))
        assertNull(c.update(45.0001, 6.0)) // 11 m
        val east = c.update(45.0, 6.0004)!! // 31 m east of the start
        assertEquals(90.0, Math.toDegrees(east), 20.0)
        // Jitter of a few metres doesn't change it.
        assertEquals(east, c.update(45.00005, 6.00042))
    }
}
