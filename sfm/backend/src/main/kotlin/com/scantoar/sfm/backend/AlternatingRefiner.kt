package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.Mat3
import com.scantoar.sfm.backend.math.Rigid
import com.scantoar.sfm.backend.math.Vec3
import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.MatOfPoint2f
import org.opencv.core.MatOfPoint3f
import org.opencv.core.Point
import org.opencv.core.Point3

/**
 * A cheap stand-in for bundle adjustment: alternately refines every registered pose with
 * Levenberg-Marquardt PnP against the current points, then re-triangulates every track from
 * all registered views. Each step lowers reprojection error with the other held fixed, which
 * spreads the drift accumulated during incremental registration across the whole trajectory.
 * Full bundle adjustment (joint optimisation) remains a stretch goal.
 */
class AlternatingRefiner(private val config: SfmConfig) {

    fun run(map: SparseMap, onProgress: (Float) -> Unit = {}) {
        for (round in 0 until config.refinementRounds) {
            onProgress(round.toFloat() / config.refinementRounds)
            refinePoses(map)
            retriangulate(map)
        }
        onProgress(1f)
    }

    private fun refinePoses(map: SparseMap) {
        for (k in map.keyframes.indices) {
            val pose = map.poses[k] ?: continue
            val camera = map.camera(k)
            val obj = ArrayList<Point3>()
            val img = ArrayList<Point>()
            for (track in map.tracks) {
                val point = map.points[track.id] ?: continue
                val obs = track.observationIn(k) ?: continue
                val err = PointFilter.reprojectionError(point.position, View(k, camera, obs.pixel)) ?: continue
                if (err > config.pnpRansacThresholdPx) continue
                obj += Point3(point.position.x, point.position.y, point.position.z)
                img += Point(obs.pixel.u, obs.pixel.v)
            }
            if (obj.size < config.minPnpInliers) continue
            refinePose(map.keyframes[k].intrinsics, pose, obj, img)?.let { map.poses[k] = it }
        }
    }

    private fun refinePose(
        k: com.scantoar.shared.Intrinsics, pose: Rigid, obj: List<Point3>, img: List<Point>,
    ): Rigid? {
        val objMat = MatOfPoint3f(*obj.toTypedArray())
        val imgMat = MatOfPoint2f(*img.toTypedArray())
        val cameraMatrix = Mat(3, 3, CvType.CV_64F).apply {
            put(0, 0, k.fx.toDouble(), 0.0, k.cx.toDouble(), 0.0, k.fy.toDouble(), k.cy.toDouble(), 0.0, 0.0, 1.0)
        }
        val dist = MatOfDouble()
        val rmat = Mat(3, 3, CvType.CV_64F).apply { put(0, 0, *pose.r.toRowMajor()) }
        val rvec = Mat()
        val tvec = Mat(3, 1, CvType.CV_64F).apply { put(0, 0, pose.t.x, pose.t.y, pose.t.z) }
        try {
            Calib3d.Rodrigues(rmat, rvec)
            Calib3d.solvePnPRefineLM(objMat, imgMat, cameraMatrix, dist, rvec, tvec)
            Calib3d.Rodrigues(rvec, rmat)
            val r = DoubleArray(9).also { rmat.get(0, 0, it) }
            val t = DoubleArray(3).also { tvec.get(0, 0, it) }
            val refined = Rigid(Mat3(r), Vec3(t[0], t[1], t[2]))
            return if (refined.t.isFinite()) refined else null
        } finally {
            objMat.release(); imgMat.release(); cameraMatrix.release(); dist.release()
            rmat.release(); rvec.release(); tvec.release()
        }
    }

    private fun retriangulate(map: SparseMap) {
        map.points.clear()
        for (track in map.tracks) {
            val views = map.registeredViews(track)
            if (views.size < 2) continue
            Triangulation.triangulateRobust(track.id, views, config)?.let { map.points[track.id] = it }
        }
    }
}
