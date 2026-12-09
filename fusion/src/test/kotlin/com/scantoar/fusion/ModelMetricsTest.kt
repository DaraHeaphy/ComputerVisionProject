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
        val dimensions = ModelMetrics.widthHeightDepth(cube, minHeightMetres = 0.01)!!
        assertEquals(0.1, dimensions.x, 1e-6) // only the two raised points remain
        assertEquals(0.2, dimensions.y, 1e-6)
        assertEquals(0.1, dimensions.z, 1e-6)
        val all = ModelMetrics.trimmedBounds(cube)!!
        assertEquals(0.4, all.size.x, 1e-6)
    }

    @Test
    fun `trimming removes outliers`() {
        val points = FloatArray(300) { i -> if (i % 3 == 1) 0.1f else (i % 7) * 0.01f } + floatArrayOf(5f, 0.1f, 0f)
        val trimmed = ModelMetrics.trimmedBounds(points, trimFraction = 0.02)!!
        assertEquals(0.06, trimmed.max.x, 1e-6)
    }

    @Test
    fun `relative errors per axis`() {
        val errors = ModelMetrics.relativeErrorPerAxis(Vec3(0.22, 0.18, 0.2), Vec3(0.2, 0.2, 0.2))
        assertEquals(0.1, errors.x, 1e-9)
        assertEquals(0.1, errors.y, 1e-9)
        assertEquals(0.0, errors.z, 1e-9)
    }

    @Test
    fun `no bounds without points`() {
        assertNull(ModelMetrics.trimmedBounds(FloatArray(0)))
        assertNull(ModelMetrics.trimmedBounds(floatArrayOf(0f, 0f, 0f), minHeightMetres = 0.01))
    }
}
