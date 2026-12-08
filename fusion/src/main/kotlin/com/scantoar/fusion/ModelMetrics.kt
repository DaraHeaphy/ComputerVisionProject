package com.scantoar.fusion

import com.scantoar.sfm.backend.math.Vec3
import kotlin.math.abs

/** Measurements of a reconstructed model, for the evaluation in plan section 9. */
object ModelMetrics {
    class Bounds(val min: Vec3, val max: Vec3) {
        val size: Vec3 get() = max - min
    }

    /**
     * Axis-aligned bounds of object-local vertices with `y >= minHeightMetres`.
     * Use a small [minHeightMetres] to ignore table points kept inside the scan volume, and
     * [trimFraction] (e.g. 0.01) to ignore that fraction of extreme values per axis and side.
     */
    fun bounds(vertices: FloatArray, minHeightMetres: Double = 0.0, trimFraction: Double = 0.0): Bounds? {
        require(trimFraction in 0.0..0.25)
        val kept = (0 until vertices.size / 3).filter { vertices[3 * it + 1] >= minHeightMetres }
        if (kept.isEmpty()) return null
        fun axis(a: Int): Pair<Double, Double> {
            val values = kept.map { vertices[3 * it + a].toDouble() }.sorted()
            val cut = (values.size * trimFraction).toInt().coerceAtMost((values.size - 1) / 2)
            return values[cut] to values[values.size - 1 - cut]
        }
        val (x0, x1) = axis(0)
        val (y0, y1) = axis(1)
        val (z0, z1) = axis(2)
        return Bounds(Vec3(x0, y0, z0), Vec3(x1, y1, z1))
    }

    /**
     * Width (x), height above the support plane (y) and depth (z), comparable to ruler
     * measurements of the object. Height is measured from y = 0, the support plane.
     */
    fun dimensions(vertices: FloatArray, minHeightMetres: Double = 0.01, trimFraction: Double = 0.0): Vec3? {
        val b = bounds(vertices, minHeightMetres, trimFraction) ?: return null
        return Vec3(b.size.x, b.max.y, b.size.z)
    }

    /** Per-axis |measured − reference| / reference. */
    fun relativeErrors(measured: Vec3, reference: Vec3): Vec3 = Vec3(
        abs(measured.x - reference.x) / reference.x,
        abs(measured.y - reference.y) / reference.y,
        abs(measured.z - reference.z) / reference.z,
    )
}
