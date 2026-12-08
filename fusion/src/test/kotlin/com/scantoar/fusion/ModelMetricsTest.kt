package com.scantoar.fusion

import com.scantoar.sfm.backend.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ModelMetricsTest {
    private val cube = floatArrayOf(
        -0.1f, 0.0f, -0.1f,
        0.1f, 0.2f, 0.1f,
        0.0f, 0.1f, 0.0f,
        0.3f, 0.0f, 0.3f, // table point
    )

    @Test
    fun `dimensions ignore table points and measure height from the plane`() {
        val d = ModelMetrics.dimensions(cube, minHeightMetres = 0.01)!!
        assertEquals(0.1, d.x, 1e-6) // only the two raised points remain
        assertEquals(0.2, d.y, 1e-6)
        assertEquals(0.1, d.z, 1e-6)
        val all = ModelMetrics.bounds(cube)!!
        assertEquals(0.4, all.size.x, 1e-6)
    }

    @Test
    fun `trimming removes outliers`() {
        val pts = FloatArray(300) { i -> if (i % 3 == 1) 0.1f else (i % 7) * 0.01f } + floatArrayOf(5f, 0.1f, 0f)
        val trimmed = ModelMetrics.bounds(pts, trimFraction = 0.02)!!
        assertEquals(0.06, trimmed.max.x, 1e-6)
    }

    @Test
    fun `relative errors per axis`() {
        val e = ModelMetrics.relativeErrors(Vec3(0.22, 0.18, 0.2), Vec3(0.2, 0.2, 0.2))
        assertEquals(0.1, e.x, 1e-9)
        assertEquals(0.1, e.y, 1e-9)
        assertEquals(0.0, e.z, 1e-9)
    }

    @Test
    fun `no bounds without points`() {
        assertNull(ModelMetrics.bounds(FloatArray(0)))
        assertNull(ModelMetrics.bounds(floatArrayOf(0f, 0f, 0f), minHeightMetres = 0.01))
    }
}
