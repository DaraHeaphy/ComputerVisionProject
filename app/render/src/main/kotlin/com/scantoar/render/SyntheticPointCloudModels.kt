package com.scantoar.render

import com.scantoar.shared.ScannedModel

/** Stand-in models for checking the renderer before a real scan exists. */
object SyntheticPointCloudModels {
    /**
     * Points on the six faces of a cube, in the object-local frame (x and z centred on 0, y from 0 upwards),
     * coloured red along x, green along y and blue along z so its orientation is visible.
     */
    fun createColourGradientCubeSurface(cubeEdgeMetres: Float = 0.2f, pointsAlongEachEdge: Int = 21): ScannedModel {
        require(pointsAlongEachEdge >= 2) { "A cube edge needs at least two points" }
        val lastGridIndex = pointsAlongEachEdge - 1
        val spacingBetweenPointsMetres = cubeEdgeMetres / lastGridIndex
        val vertexCoordinates = ArrayList<Float>()
        val vertexColours = ArrayList<Float>()

        for (gridIndexX in 0..lastGridIndex) {
            for (gridIndexY in 0..lastGridIndex) {
                for (gridIndexZ in 0..lastGridIndex) {
                    val pointIsOnCubeSurface =
                        gridIndexX == 0 || gridIndexX == lastGridIndex || gridIndexY == 0 || gridIndexY == lastGridIndex || gridIndexZ == 0 || gridIndexZ == lastGridIndex
                    if (!pointIsOnCubeSurface) continue

                    vertexCoordinates += gridIndexX * spacingBetweenPointsMetres - cubeEdgeMetres / 2
                    vertexCoordinates += gridIndexY * spacingBetweenPointsMetres
                    vertexCoordinates += gridIndexZ * spacingBetweenPointsMetres - cubeEdgeMetres / 2
                    vertexColours += gridIndexX / lastGridIndex.toFloat()
                    vertexColours += gridIndexY / lastGridIndex.toFloat()
                    vertexColours += gridIndexZ / lastGridIndex.toFloat()
                }
            }
        }
        return ScannedModel(vertices = vertexCoordinates.toFloatArray(), colors = vertexColours.toFloatArray())
    }
}
