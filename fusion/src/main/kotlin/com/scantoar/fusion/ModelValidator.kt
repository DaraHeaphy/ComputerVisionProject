package com.scantoar.fusion

import com.scantoar.shared.ReconstructionException
import com.scantoar.shared.ScannedModel

// enforces the scanned model contract before a model leaves the reconstruction
object ModelValidator {
    // throws a reconstruction exception describing the first violation
    fun validate(model: ScannedModel) {
        val v = model.vertices
        fail(v.isEmpty()) { "Model is empty" }
        fail(v.size % 3 != 0) { "Vertex array length ${v.size} is not a multiple of 3" }
        fail(model.colors.size != v.size) { "Colour array length ${model.colors.size} does not match ${v.size} vertex values" }
        fail(v.any { !it.isFinite() }) { "Model has non-finite vertex coordinates" }
        fail(model.colors.any { !it.isFinite() || it < 0f || it > 1f }) { "Model colours must be finite and within [0, 1]" }
        model.normals?.let { n ->
            fail(n.size != v.size) { "Normal array length ${n.size} does not match ${v.size} vertex values" }
            fail(n.any { !it.isFinite() }) { "Model has non-finite normals" }
        }
        model.indices?.let { idx ->
            val vertexCount = v.size / 3
            fail(idx.isEmpty() || idx.size % 3 != 0) { "Index array length ${idx.size} is not a positive multiple of 3" }
            fail(idx.any { it < 0 || it >= vertexCount }) { "Triangle index out of range for $vertexCount vertices" }
        }
    }

    // throws with the message when the condition holds
    private inline fun fail(condition: Boolean, message: () -> String) {
        if (condition) throw ReconstructionException(message())
    }
}
