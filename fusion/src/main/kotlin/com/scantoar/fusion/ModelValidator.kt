package com.scantoar.fusion

import com.scantoar.shared.ReconstructionException
import com.scantoar.shared.ScannedModel

/** Checks a [ScannedModel] against the shared contract. The renderer trusts the contract, so violations are caught here rather than on screen. */
object ModelValidator {
    /**
     * Validates array lengths, finiteness, colour range and triangle indices.
     *
     * @throws ReconstructionException describing the first violation found.
     */
    fun requireValidModel(model: ScannedModel) {
        val vertices = model.vertices
        failIf(vertices.isEmpty()) { "Model is empty" }
        failIf(vertices.size % 3 != 0) { "Vertex array length ${vertices.size} is not a multiple of 3" }
        failIf(model.colors.size != vertices.size) { "Colour array length ${model.colors.size} does not match ${vertices.size} vertex values" }
        failIf(vertices.any { !it.isFinite() }) { "Model has non-finite vertex coordinates" }
        failIf(model.colors.any { !it.isFinite() || it < 0f || it > 1f }) { "Model colours must be finite and within [0, 1]" }
        model.normals?.let { normals ->
            failIf(normals.size != vertices.size) { "Normal array length ${normals.size} does not match ${vertices.size} vertex values" }
            failIf(normals.any { !it.isFinite() }) { "Model has non-finite normals" }
        }
        model.indices?.let { indices ->
            val vertexCount = vertices.size / 3
            failIf(indices.isEmpty() || indices.size % 3 != 0) { "Index array length ${indices.size} is not a positive multiple of 3" }
            failIf(indices.any { it < 0 || it >= vertexCount }) { "Triangle index out of range for $vertexCount vertices" }
        }
    }

    /** Throws a [ReconstructionException] with [message] when [condition] holds. */
    private inline fun failIf(condition: Boolean, message: () -> String) {
        if (condition) throw ReconstructionException(message())
    }
}
