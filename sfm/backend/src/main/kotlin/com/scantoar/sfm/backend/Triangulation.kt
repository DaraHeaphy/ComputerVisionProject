package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.Svd
import com.scantoar.sfm.backend.math.Vec3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot

data class View(val keyframeIndex: Int, val camera: PosedCamera, val pixel: Pixel)

class TriangulatedPoint(val trackId: Int, val position: Vec3, val views: List<View>)

object Triangulation {

    // linear (dlt) triangulation; null when the solution is at infinity
    fun triangulateLinear(views: List<View>): Vec3? {
        if (views.size < 2) return null
        val rows = views.flatMap(::dltRowsFor).flatMap { it.asList() }.toDoubleArray()
        val solution = Svd.decompose(rows, views.size * 2, 4).rightVectorOfSmallestSingularValue()
        val w = solution[3]
        if (abs(w) < 1e-12) return null
        return Vec3(solution[0] / w, solution[1] / w, solution[2] / w).takeIf { it.isFinite() }
    }

    // one bad observation should cost that observation, not the whole point
    fun triangulateDroppingWorstViews(trackId: Int, views: List<View>, config: SfmConfig): TriangulatedPoint? {
        var remaining = views
        while (remaining.size >= 2) {
            val position = triangulateLinear(remaining) ?: return null
            if (PointChecks.isAcceptable(position, remaining, config)) return TriangulatedPoint(trackId, position, remaining)
            remaining = remaining - worstView(position, remaining)
        }
        return null
    }

    // rows x*p3 - p1 and y*p3 - p2 of the projection matrix p = [r | t], in normalised coordinates
    private fun dltRowsFor(view: View): List<DoubleArray> {
        val n = view.camera.intrinsics.toNormalisedCoordinates(view.pixel)
        val r = view.camera.cameraFromWorld.rotation
        val t = view.camera.cameraFromWorld.translation
        val p1 = doubleArrayOf(r[0, 0], r[0, 1], r[0, 2], t.x)
        val p2 = doubleArrayOf(r[1, 0], r[1, 1], r[1, 2], t.y)
        val p3 = doubleArrayOf(r[2, 0], r[2, 1], r[2, 2], t.z)
        return listOf(
            DoubleArray(4) { n.u * p3[it] - p1[it] },
            DoubleArray(4) { n.v * p3[it] - p2[it] },
        )
    }

    private fun worstView(position: Vec3, views: List<View>): View =
        views.maxBy { PointChecks.reprojectionErrorPx(position, it) ?: Double.POSITIVE_INFINITY }
}

object PointChecks {

    fun isAcceptable(position: Vec3, views: List<View>, config: SfmConfig): Boolean =
        position.isFinite() &&
            isInFrontOfAndReprojectsWithinLimit(position, views, config.maxReprojectionPx) &&
            widestViewingRayAngleDegrees(views) >= config.minTriangulationAngleDeg

    // null when the point is behind the camera
    fun reprojectionErrorPx(position: Vec3, view: View): Double? {
        val projected = view.camera.projectOrNullIfBehind(position) ?: return null
        return hypot(projected.u - view.pixel.u, projected.v - view.pixel.v)
    }

    // uses the observed rays, not rays to the triangulated point: with a shared camera centre
    // dlt returns that centre, and rays to it would show a large but meaningless angle
    fun widestViewingRayAngleDegrees(views: List<View>): Double {
        val rays = views.map { it.camera.viewingRayThrough(it.pixel) }
        var widest = 0.0
        for (i in rays.indices) {
            for (j in i + 1 until rays.size) {
                val cosine = (rays[i] dot rays[j]).coerceIn(-1.0, 1.0)
                widest = maxOf(widest, Math.toDegrees(acos(cosine)))
            }
        }
        return widest
    }

    private fun isInFrontOfAndReprojectsWithinLimit(position: Vec3, views: List<View>, maxErrorPx: Double) =
        views.all { view -> reprojectionErrorPx(position, view)?.let { it <= maxErrorPx } ?: false }
}
