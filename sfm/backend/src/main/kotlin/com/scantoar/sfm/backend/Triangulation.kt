package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.Svd
import com.scantoar.sfm.backend.math.Vec3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot

/** One view of a point: the camera and where the point was seen. */
data class View(val keyframe: Int, val camera: PosedCamera, val pixel: Pixel)

/** A triangulated point together with the views that support it. */
class MapPoint(val trackId: Int, val position: Vec3, val views: List<View>)

object Triangulation {
    /**
     * Linear multi-view triangulation (DLT) in normalised image coordinates.
     * Each view contributes two rows `x·P₃ − P₁` and `y·P₃ − P₂` with `P = [R | t]`;
     * the point is the right singular vector of the smallest singular value.
     * Returns null when the solution is at infinity or not finite.
     */
    fun triangulate(views: List<View>): Vec3? {
        if (views.size < 2) return null
        val a = DoubleArray(views.size * 2 * 4)
        for ((i, view) in views.withIndex()) {
            val n = view.camera.intrinsics.normalise(view.pixel)
            val r = view.camera.cameraFromWorld.r
            val t = view.camera.cameraFromWorld.t
            val p0 = doubleArrayOf(r[0, 0], r[0, 1], r[0, 2], t.x)
            val p1 = doubleArrayOf(r[1, 0], r[1, 1], r[1, 2], t.y)
            val p2 = doubleArrayOf(r[2, 0], r[2, 1], r[2, 2], t.z)
            for (c in 0 until 4) {
                a[(2 * i) * 4 + c] = n.u * p2[c] - p0[c]
                a[(2 * i + 1) * 4 + c] = n.v * p2[c] - p1[c]
            }
        }
        val svd = Svd.decompose(a, views.size * 2, 4)
        val last = (svd.vtRows - 1) * svd.vtCols
        val w = svd.vt[last + 3]
        if (abs(w) < 1e-12) return null
        val p = Vec3(svd.vt[last] / w, svd.vt[last + 1] / w, svd.vt[last + 2] / w)
        return if (p.isFinite()) p else null
    }

    /**
     * Triangulates and filters, dropping the worst view and retrying while at least two remain.
     * Returns a point only if it passes [PointFilter.accepts] with every view it keeps.
     */
    fun triangulateRobust(trackId: Int, views: List<View>, config: SfmConfig): MapPoint? {
        var current = views
        while (current.size >= 2) {
            val p = triangulate(current) ?: return null
            if (PointFilter.accepts(p, current, config)) return MapPoint(trackId, p, current)
            val worst = current.maxBy { PointFilter.reprojectionError(p, it) ?: Double.POSITIVE_INFINITY }
            current = current - worst
        }
        return null
    }
}

object PointFilter {
    /** Pixel distance between the projection of [p] and the observation, or null if [p] is behind the camera. */
    fun reprojectionError(p: Vec3, view: View): Double? {
        val px = view.camera.project(p) ?: return null
        return hypot(px.u - view.pixel.u, px.v - view.pixel.v)
    }

    /**
     * Largest angle, in degrees, between the observed viewing rays of a point, in world coordinates.
     *
     * Rays come from the pixels and camera rotations, not from the triangulated point: with (near-)coincident camera
     * centres, DLT returns the shared centre itself, and rays drawn from the centres to that point
     * would show a large, meaningless angle. Observed rays correctly give zero parallax there.
     */
    fun maxTriangulationAngleDeg(views: List<View>): Double {
        val rays = views.map { v ->
            val n = v.camera.intrinsics.normalise(v.pixel)
            (v.camera.cameraFromWorld.r.transpose() * Vec3(n.u, n.v, 1.0)).normalized()
        }
        var best = 0.0
        for (i in rays.indices) for (j in i + 1 until rays.size) {
            val cos = (rays[i] dot rays[j]).coerceIn(-1.0, 1.0)
            best = maxOf(best, Math.toDegrees(acos(cos)))
        }
        return best
    }

    /** Cheirality, reprojection and triangulation-angle checks from the plan. */
    fun accepts(p: Vec3, views: List<View>, config: SfmConfig): Boolean {
        if (!p.isFinite()) return false
        for (v in views) {
            val err = reprojectionError(p, v) ?: return false
            if (err > config.maxReprojectionPx) return false
        }
        return maxTriangulationAngleDeg(views) >= config.minTriangulationAngleDeg
    }
}
