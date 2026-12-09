package com.scantoar.fusion

import com.scantoar.sfm.backend.math.Vec3
import kotlin.math.abs

// measurements for the evaluation in section 9 of the plan
object ModelMetrics {
    class Bounds(val min: Vec3, val max: Vec3) {
        val size: Vec3 get() = max - min
    }

    // trimming ignores a fraction of extreme values on each side, so a few stray points do not set the size
    fun trimmedBounds(vertices: FloatArray, minHeightMetres: Double = 0.0, trimFraction: Double = 0.0): Bounds? {
        require(trimFraction in 0.0..0.25)
        val kept = (0 until vertices.size / 3).filter { vertices[3 * it + 1] >= minHeightMetres }
        if (kept.isEmpty()) return null
        val (minX, maxX) = trimmedRange(kept.map { vertices[3 * it].toDouble() }, trimFraction)
        val (minY, maxY) = trimmedRange(kept.map { vertices[3 * it + 1].toDouble() }, trimFraction)
        val (minZ, maxZ) = trimmedRange(kept.map { vertices[3 * it + 2].toDouble() }, trimFraction)
        return Bounds(Vec3(minX, minY, minZ), Vec3(maxX, maxY, maxZ))
    }

    // height is measured from the support plane, like a ruler held next to the object;
    // the minimum height leaves out the table around it
    fun widthHeightDepth(vertices: FloatArray, minHeightMetres: Double = 0.01, trimFraction: Double = 0.0): Vec3? {
        val bounds = trimmedBounds(vertices, minHeightMetres, trimFraction) ?: return null
        return Vec3(bounds.size.x, bounds.max.y, bounds.size.z)
    }

    fun relativeErrorPerAxis(measured: Vec3, reference: Vec3): Vec3 = Vec3(
        abs(measured.x - reference.x) / reference.x,
        abs(measured.y - reference.y) / reference.y,
        abs(measured.z - reference.z) / reference.z,
    )

    private fun trimmedRange(values: List<Double>, trimFraction: Double): Pair<Double, Double> {
        val sorted = values.sorted()
        val cut = (sorted.size * trimFraction).toInt().coerceAtMost((sorted.size - 1) / 2)
        return sorted[cut] to sorted[sorted.size - 1 - cut]
    }
}
