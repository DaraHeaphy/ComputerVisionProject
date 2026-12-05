package com.scantoar.fusion

import com.scantoar.shared.ReconstructionException
import com.scantoar.shared.ScannedModel
import kotlin.test.Test
import kotlin.test.assertFailsWith

class ModelValidatorTest {
    private val v = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)
    private val c = FloatArray(9) { 0.5f }

    @Test
    fun `accepts valid point clouds and meshes`() {
        ModelValidator.validate(ScannedModel(v, c))
        ModelValidator.validate(ScannedModel(v, c, intArrayOf(0, 1, 2), FloatArray(9)))
    }

    @Test
    fun `rejects contract violations`() {
        val bad = listOf(
            ScannedModel(FloatArray(0), FloatArray(0)),
            ScannedModel(floatArrayOf(0f, 0f), floatArrayOf(0f, 0f)),
            ScannedModel(v, FloatArray(6)),
            ScannedModel(v.copyOf().also { it[4] = Float.NaN }, c),
            ScannedModel(v, c.copyOf().also { it[0] = 1.5f }),
            ScannedModel(v, c, intArrayOf(0, 1, 3)),
            ScannedModel(v, c, intArrayOf(0, 1)),
            ScannedModel(v, c, normals = FloatArray(3)),
        )
        for (m in bad) assertFailsWith<ReconstructionException> { ModelValidator.validate(m) }
    }
}
