package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.Mat3
import com.scantoar.sfm.backend.math.Rigid
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.Intrinsics
import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.MatOfPoint2f
import org.opencv.core.MatOfPoint3f
import org.opencv.core.Point
import org.opencv.core.Point3

/**
 * Registers the remaining keyframes one at a time (plan section 7, step 3).
 *
 * Each round picks the unregistered keyframe that sees the most triangulated points,
 * solves its pose with PnP RANSAC, refines it with Levenberg-Marquardt on the inliers,
 * then triangulates tracks that have just become visible in two registered views.
 * A keyframe that fails is retried only once it sees more points than at its last attempt,
 * so unregistered keyframes are counted, not fatal.
 */
class IncrementalMapper(private val config: SfmConfig) {

    fun run(map: SparseMap, onProgress: (Float) -> Unit = {}) {
        val lastAttempt = IntArray(map.keyframes.size) { -1 }
        triangulateNewTracks(map)
        while (true) {
            onProgress(map.registeredCount.toFloat() / map.keyframes.size)
            val (next, correspondences) = bestCandidate(map, lastAttempt) ?: break
            lastAttempt[next] = correspondences.size
            val pose = solvePose(map.keyframes[next].intrinsics, correspondences) ?: continue
            map.poses[next] = pose
            extendPoints(map, next)
            triangulateNewTracks(map)
        }
        onProgress(map.registeredCount.toFloat() / map.keyframes.size)
    }

    private class Correspondence(val point: MapPoint, val pixel: Pixel)

    private fun bestCandidate(map: SparseMap, lastAttempt: IntArray): Pair<Int, List<Correspondence>>? {
        var best: Pair<Int, List<Correspondence>>? = null
        for (k in map.keyframes.indices) {
            if (map.isRegistered(k)) continue
            val c = correspondences(map, k)
            if (c.size < config.minPnpInliers || c.size <= lastAttempt[k]) continue
            if (best == null || c.size > best.second.size) best = k to c
        }
        return best
    }

    private fun correspondences(map: SparseMap, k: Int): List<Correspondence> =
        map.tracks.mapNotNull { track ->
            val point = map.points[track.id] ?: return@mapNotNull null
            val obs = track.observationIn(k) ?: return@mapNotNull null
            Correspondence(point, obs.pixel)
        }

    private fun solvePose(k: Intrinsics, c: List<Correspondence>): Rigid? {
        val objPts = c.map { Point3(it.point.position.x, it.point.position.y, it.point.position.z) }.toTypedArray()
        val imgPts = c.map { Point(it.pixel.u, it.pixel.v) }.toTypedArray()
        val obj = MatOfPoint3f(*objPts)
        val img = MatOfPoint2f(*imgPts)
        val cameraMatrix = Mat(3, 3, CvType.CV_64F).apply {
            put(0, 0, k.fx.toDouble(), 0.0, k.cx.toDouble(), 0.0, k.fy.toDouble(), k.cy.toDouble(), 0.0, 0.0, 1.0)
        }
        val dist = MatOfDouble()
        val rvec = Mat()
        val tvec = Mat()
        val inliers = Mat()
        val rmat = Mat()
        try {
            val ok = Calib3d.solvePnPRansac(
                obj, img, cameraMatrix, dist, rvec, tvec, false,
                config.pnpIterations, config.pnpRansacThresholdPx.toFloat(), config.pnpConfidence, inliers,
                Calib3d.SOLVEPNP_EPNP,
            )
            if (!ok || inliers.rows() < config.minPnpInliers) return null
            if (config.refinePnp) {
                val idx = IntArray(inliers.rows()).also { inliers.get(0, 0, it) }
                val objIn = MatOfPoint3f(*Array(idx.size) { objPts[idx[it]] })
                val imgIn = MatOfPoint2f(*Array(idx.size) { imgPts[idx[it]] })
                try {
                    Calib3d.solvePnPRefineLM(objIn, imgIn, cameraMatrix, dist, rvec, tvec)
                } finally {
                    objIn.release(); imgIn.release()
                }
            }
            Calib3d.Rodrigues(rvec, rmat)
            val r = DoubleArray(9).also { rmat.get(0, 0, it) }
            val t = DoubleArray(3).also { tvec.get(0, 0, it) }
            val pose = Rigid(Mat3(r), Vec3(t[0], t[1], t[2]))
            return if (pose.t.isFinite()) pose else null
        } finally {
            obj.release(); img.release(); cameraMatrix.release(); dist.release()
            rvec.release(); tvec.release(); inliers.release(); rmat.release()
        }
    }

    /** Adds the new keyframe as a view of existing points it observes consistently. */
    private fun extendPoints(map: SparseMap, k: Int) {
        val camera = map.camera(k)
        for (track in map.tracks) {
            val point = map.points[track.id] ?: continue
            val obs = track.observationIn(k) ?: continue
            val view = View(k, camera, obs.pixel)
            val err = PointFilter.reprojectionError(point.position, view) ?: continue
            if (err <= config.maxReprojectionPx) {
                map.points[track.id] = MapPoint(track.id, point.position, point.views + view)
            }
        }
    }

    /** Triangulates tracks without a point that are now seen by at least two registered keyframes. */
    private fun triangulateNewTracks(map: SparseMap) {
        for (track in map.tracks) {
            if (track.id in map.points) continue
            val views = map.registeredViews(track)
            if (views.size < 2) continue
            Triangulation.triangulateRobust(track.id, views, config)?.let { map.points[track.id] = it }
        }
    }
}
