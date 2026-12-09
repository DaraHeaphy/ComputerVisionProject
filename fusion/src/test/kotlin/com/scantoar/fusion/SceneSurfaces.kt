package com.scantoar.fusion

import com.scantoar.fixtures.SyntheticScene
import com.scantoar.sfm.backend.math.Vec3
import kotlin.math.abs
import kotlin.math.max

// ground truth for the synthetic box on a table, in the scan volume's object frame
object SceneSurfaces {

    fun distancesToSurface(scene: SyntheticScene, points: ColoredPoints): List<Double> =
        (0 until points.size).map { distanceToSurface(scene, objectPoint(points, it)) }

    // fraction of evenly spaced samples on the box's visible faces that have a model point within the radius
    fun boxSurfaceCoverage(scene: SyntheticScene, points: ColoredPoints, radiusMetres: Double): Double {
        val samples = boxSurfaceSamples(scene.config.boxSize)
        val modelPoints = (0 until points.size).map { objectPoint(points, it) }
        return samples.count { sample -> modelPoints.any { (it - sample).length() <= radiusMetres } }.toDouble() / samples.size
    }

    private fun objectPoint(points: ColoredPoints, index: Int) = Vec3(
        points.positions[3 * index].toDouble(),
        points.positions[3 * index + 1].toDouble(),
        points.positions[3 * index + 2].toDouble(),
    )

    private fun distanceToSurface(scene: SyntheticScene, p: Vec3): Double {
        val half = scene.config.boxSize / 2
        val height = scene.config.boxSize
        val dx = abs(p.x) - half
        val dz = abs(p.z) - half
        val outsideBox = Vec3(max(dx, 0.0), max(max(p.y - height, -p.y), 0.0), max(dz, 0.0)).length()
        val insideBox = minOf(-dx, -dz, height - p.y, p.y)
        val toBox = if (outsideBox > 0) outsideBox else insideBox
        val toTable = abs(p.y)
        return minOf(toBox, toTable)
    }

    // the top and four sides; the bottom rests on the table and is never seen
    private fun boxSurfaceSamples(boxSize: Double, perAxis: Int = 10): List<Vec3> {
        val half = boxSize / 2
        val steps = (0 until perAxis).map { (it + 0.5) / perAxis }
        return steps.flatMap { a ->
            steps.flatMap { b ->
                val across = (a * 2 - 1) * half
                val other = (b * 2 - 1) * half
                val up = b * boxSize
                listOf(
                    Vec3(across, boxSize, other),
                    Vec3(half, up, across),
                    Vec3(-half, up, across),
                    Vec3(across, up, half),
                    Vec3(across, up, -half),
                )
            }
        }
    }
}
