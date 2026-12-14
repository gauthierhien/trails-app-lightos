package com.gauthierhien.trails

import com.gauthierhien.trails.render.Camera
import com.gauthierhien.trails.render.Mercator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CameraTest {
    private val cx = 0.5186; private val cy = 0.3557; private val zoom = 14.3
    private val out = FloatArray(2)

    @Test
    fun `flat and north up is the plain top-down map`() {
        val cam = Camera(cx, cy, zoom, 0.0, 0.0, 1080f, 800f)
        val s = Mercator.worldPx(zoom)
        val wx = cx + 120 / s; val wy = cy - 75 / s
        cam.project(wx, wy, out)
        assertEquals(540f + 120f, out[0], 0.01f)
        assertEquals(400f - 75f, out[1], 0.01f)
    }

    @Test
    fun `heading east puts east at the top`() {
        val cam = Camera(cx, cy, zoom, Math.toRadians(90.0), 0.0, 1080f, 800f)
        val s = Mercator.worldPx(zoom)
        cam.project(cx + 100 / s, cy, out)
        assertEquals(540f, out[0], 0.01f)
        assertEquals(300f, out[1], 0.01f)
    }

    @Test
    fun `unproject undoes project, rotated and tilted`() {
        for (tilt in listOf(0.0, 0.4, Camera.MAX_TILT)) for (bearing in listOf(0.0, 1.0, -2.5)) {
            val cam = Camera(cx, cy, zoom, bearing, tilt, 1080f, 800f)
            for ((x, y) in listOf(10.0 to 790.0, 540.0 to 400.0, 1000.0 to 300.0)) {
                val w = cam.unproject(x, y) ?: continue
                cam.project(w[0], w[1], out)
                assertEquals(x, out[0].toDouble(), 0.05, "tilt $tilt bearing $bearing")
                assertEquals(y, out[1].toDouble(), 0.05, "tilt $tilt bearing $bearing")
            }
        }
    }

    @Test
    fun `tilted, the centre keeps its scale and the far ground shrinks to a horizon`() {
        val cam = Camera(cx, cy, zoom, 0.0, Camera.MAX_TILT, 1080f, 800f)
        val s = Mercator.worldPx(zoom)
        assertEquals(cam.focal, cam.depth(cx, cy), 1e-6)
        val nearStep = run { cam.project(cx + 10 / s, cy, out); out[0] - cam.anchorX.toFloat() }
        assertEquals(10f, nearStep, 0.01f)
        // Far ahead (north), the same 10 px across look smaller.
        val far = cy - 3000 / s
        cam.project(cx, far, out); val x0 = out[0]
        cam.project(cx + 10 / s, far, out)
        assertTrue(out[0] - x0 < 5f)
        // Above the horizon there's no ground.
        assertNull(cam.unproject(540.0, -2000.0))
        assertNotNull(cam.unproject(540.0, 790.0))
        assertTrue(cam.farY > 0 && cam.farY < cam.anchorY)
    }
}
