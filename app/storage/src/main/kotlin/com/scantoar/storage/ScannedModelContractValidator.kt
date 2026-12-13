package com.scantoar.storage

import com.scantoar.shared.ScannedModel

/** Checks a [ScannedModel] against the team's shared model contract before saving and after loading. */
internal object ScannedModelContractValidator {
    /** The model rules from the team contract. Throws IllegalArgumentException naming the broken rule. */
    fun validateModelAgainstContract(model: ScannedModel) {
        require(model.vertices.isNotEmpty() && model.vertices.size % 3 == 0) { "Vertices must be non-empty xyz triples" }
        require(model.colors.size == model.vertices.size) { "Colours must have one rgb triple per vertex" }
        require(model.vertices.all { coordinate -> coordinate.isFinite() }) { "Non-finite vertex coordinate" }
        require(model.colors.all { colourChannel -> colourChannel.isFinite() && colourChannel in 0f..1f }) {
            "Colour outside [0,1]"
        }
        val vertexNormals = model.normals
        if (vertexNormals != null) {
            require(vertexNormals.size == model.vertices.size) { "Normals must have one triple per vertex" }
            require(vertexNormals.all { normalComponent -> normalComponent.isFinite() }) { "Non-finite normal" }
        }
        val triangleIndices = model.indices
        if (triangleIndices != null) {
            val vertexCount = model.vertices.size / 3
            require(triangleIndices.isNotEmpty() && triangleIndices.size % 3 == 0) {
                "Indices must be a non-empty list of triangle triples"
            }
            require(triangleIndices.all { vertexIndex -> vertexIndex in 0 until vertexCount }) { "Index out of range" }
        }
    }
}
