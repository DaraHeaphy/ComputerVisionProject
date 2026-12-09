package com.scantoar.fusion

import com.scantoar.shared.ReconstructionException
import com.scantoar.shared.ScannedModel
import kotlin.test.Test
import kotlin.test.assertFailsWith

class ModelValidatorTest {
    private val vertices = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)
    private val colours = FloatArray(9) { 0.5f }

    @Test
    fun `accepts valid point clouds and meshes`() {
        ModelValidator.requireValidModel(ScannedModel(vertices, colours))
        ModelValidator.requireValidModel(ScannedModel(vertices, colours, intArrayOf(0, 1, 2), FloatArray(9)))
    }

    @Test
    fun `rejects contract violations`() {
        val bad = listOf(
            ScannedModel(FloatArray(0), FloatArray(0)),
            ScannedModel(floatArrayOf(0f, 0f), floatArrayOf(0f, 0f)),
            ScannedModel(vertices, FloatArray(6)),
            ScannedModel(vertices.copyOf().also { it[4] = Float.NaN }, colours),
            ScannedModel(vertices, colours.copyOf().also { it[0] = 1.5f }),
            ScannedModel(vertices, colours, intArrayOf(0, 1, 3)),
            ScannedModel(vertices, colours, intArrayOf(0, 1)),
            ScannedModel(vertices, colours, normals = FloatArray(3)),
        )
        for (model in bad) assertFailsWith<ReconstructionException> { ModelValidator.requireValidModel(model) }
    }
}
