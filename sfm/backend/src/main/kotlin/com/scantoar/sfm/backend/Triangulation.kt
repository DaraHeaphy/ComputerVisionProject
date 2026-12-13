package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.Svd
import com.scantoar.sfm.backend.math.Vec3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot

/** One observation of a point: the keyframe index, its posed camera and the observed pixel. */
data class View(val keyframeIndex: Int, val camera: PosedCamera, val pixel: Pixel)

/** A 3D point triangulated from a track, with the views that support it. */
class TriangulatedPoint(val trackId: Int, val position: Vec3, val views: List<View>)

/** Recovers 3D points from two or more posed views of the same track. */
object Triangulation {

    /**
     * Linear (DLT) triangulation: stacks two equations per view and solves the homogeneous system with SVD.
     *
     * @return the point in world coordinates, or null for fewer than two views or a solution at infinity.
     */
    fun triangulateLinear(views: List<View>): Vec3? {
        if (views.size < 2) return null
        val rows = views.flatMap(::dltRowsFor).flatMap { it.asList() }.toDoubleArray()
        val solution = Svd.decompose(rows, views.size * 2, 4).rightVectorOfSmallestSingularValue()
        val w = solution[3]
        if (abs(w) < 1e-12) return null
        return Vec3(solution[0] / w, solution[1] / w, solution[2] / w).takeIf { it.isFinite() }
    }

    /**
     * Triangulates [views] and, while the point fails [PointChecks.isAcceptable], drops the view with the largest
     * reprojection error and tries again. One bad observation should cost that observation, not the whole point.
     *
     * @return the accepted point, or null once fewer than two views remain.
     */
    fun triangulateDroppingWorstViews(trackId: Int, views: List<View>, config: SfmConfig): TriangulatedPoint? {
        var remaining = views
        while (remaining.size >= 2) {
            val position = triangulateLinear(remaining) ?: return null
            if (PointChecks.isAcceptable(position, remaining, config)) return TriangulatedPoint(trackId, position, remaining)
            remaining = remaining - worstView(position, remaining)
        }
        return null
    }

    /** The two DLT rows x * p3 - p1 and y * p3 - p2 of the projection matrix P = [R | t], in normalised coordinates. */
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

    /** The view in which [position] reprojects worst; a point behind a camera counts as infinitely bad. */
    private fun worstView(position: Vec3, views: List<View>): View =
        views.maxBy { PointChecks.reprojectionErrorPx(position, it) ?: Double.POSITIVE_INFINITY }
}

/** Quality checks that decide whether a triangulated point is kept. */
object PointChecks {

    /** True if the point is finite, in front of every camera within [SfmConfig.maxReprojectionPx], and seen with enough parallax. */
    fun isAcceptable(position: Vec3, views: List<View>, config: SfmConfig): Boolean =
        position.isFinite() &&
            isInFrontOfAndReprojectsWithinLimit(position, views, config.maxReprojectionPx) &&
            widestViewingRayAngleDegrees(views) >= config.minTriangulationAngleDeg

    /** The pixel distance between the projection of [position] and the observed pixel, or null when the point is behind the camera. */
    fun reprojectionErrorPx(position: Vec3, view: View): Double? {
        val projected = view.camera.projectOrNullIfBehind(position) ?: return null
        return hypot(projected.u - view.pixel.u, projected.v - view.pixel.v)
    }

    /**
     * The largest angle between any two observed viewing rays, as a measure of parallax.
     * Uses the observed rays, not rays to the triangulated point: with a shared camera centre DLT returns that centre,
     * and rays to it would show a large but meaningless angle.
     */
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

    /** True if [position] is in front of every view's camera and reprojects within [maxErrorPx]. */
    private fun isInFrontOfAndReprojectsWithinLimit(position: Vec3, views: List<View>, maxErrorPx: Double) =
        views.all { view -> reprojectionErrorPx(position, view)?.let { it <= maxErrorPx } ?: false }
}
