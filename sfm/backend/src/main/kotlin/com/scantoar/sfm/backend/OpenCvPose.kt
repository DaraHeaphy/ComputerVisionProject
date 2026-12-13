package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.Mat3
import com.scantoar.sfm.backend.math.RigidTransform
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.sfm.backend.math.toDoubleArray
import com.scantoar.shared.Intrinsics
import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.MatOfPoint2f
import org.opencv.core.MatOfPoint3f
import org.opencv.core.Point
import org.opencv.core.Point3

/** A 2D-3D correspondence: a 3D point already in the map and the [pixel] where a keyframe sees it. */
class PointMatch(val worldPoint: Vec3, val pixel: Pixel)

/** A camera pose estimated by PnP RANSAC, together with the matches that agreed with it. */
class PnpResult(val cameraFromWorld: RigidTransform, val inliers: List<PointMatch>)

/** OpenCV's Perspective-n-Point solvers, wrapped so callers work with our types and never leak native memory. */
internal object OpenCvPose {

    /**
     * Estimates a camera-from-world pose from 2D-3D matches with EPnP inside RANSAC.
     *
     * @return the pose and its inlier matches, or null if OpenCV fails or finds fewer than [SfmConfig.minPnpInliers] inliers.
     */
    fun solvePnpRansac(intrinsics: Intrinsics, matches: List<PointMatch>, config: SfmConfig): PnpResult? =
        withPnpInputs(intrinsics, matches) { objectPoints, imagePoints, cameraMatrix, noDistortion ->
            val rvec = Mat()
            val tvec = Mat()
            val inlierIndices = Mat()
            try {
                val solved = Calib3d.solvePnPRansac(
                    objectPoints, imagePoints, cameraMatrix, noDistortion, rvec, tvec, false,
                    config.pnpIterations, config.pnpRansacThresholdPx.toFloat(), config.pnpConfidence,
                    inlierIndices, Calib3d.SOLVEPNP_EPNP,
                )
                if (!solved || inlierIndices.rows() < config.minPnpInliers) return@withPnpInputs null
                val inliers = IntArray(inlierIndices.rows()).also { inlierIndices.get(0, 0, it) }.map { matches[it] }
                PnpResult(rigidTransformFromRodrigues(rvec, tvec), inliers)
            } finally {
                rvec.release()
                tvec.release()
                inlierIndices.release()
            }
        }

    /**
     * Refines [initial] by minimising the reprojection error of [matches] with Levenberg-Marquardt.
     *
     * @return the refined pose, or null if the optimisation produced a non-finite translation.
     */
    fun refineWithLevenbergMarquardt(
        intrinsics: Intrinsics,
        initial: RigidTransform,
        matches: List<PointMatch>,
    ): RigidTransform? =
        withPnpInputs(intrinsics, matches) { objectPoints, imagePoints, cameraMatrix, noDistortion ->
            val rvec = rodriguesVector(initial.rotation)
            val tvec = Mat(3, 1, CvType.CV_64F).apply {
                put(0, 0, initial.translation.x, initial.translation.y, initial.translation.z)
            }
            try {
                Calib3d.solvePnPRefineLM(objectPoints, imagePoints, cameraMatrix, noDistortion, rvec, tvec)
                rigidTransformFromRodrigues(rvec, tvec).takeIf { it.translation.isFinite() }
            } finally {
                rvec.release()
                tvec.release()
            }
        }

    /** Builds the 3x3 intrinsic matrix K = [[fx, 0, cx], [0, fy, cy], [0, 0, 1]] as an OpenCV Mat. The caller releases it. */
    fun cameraMatrix(k: Intrinsics): Mat = Mat(3, 3, CvType.CV_64F).apply {
        put(0, 0, k.fx.toDouble(), 0.0, k.cx.toDouble(), 0.0, k.fy.toDouble(), k.cy.toDouble(), 0.0, 0.0, 1.0)
    }

    /** Converts an OpenCV Rodrigues rotation vector and translation vector into a [RigidTransform]. */
    fun rigidTransformFromRodrigues(rvec: Mat, tvec: Mat): RigidTransform {
        val rotation = Mat()
        try {
            Calib3d.Rodrigues(rvec, rotation)
            return rigidTransformFromRotationMatrix(rotation, tvec)
        } finally {
            rotation.release()
        }
    }

    /** Converts an OpenCV 3x3 rotation matrix and translation vector into a [RigidTransform]. */
    fun rigidTransformFromRotationMatrix(rotation: Mat, tvec: Mat): RigidTransform {
        val t = tvec.toDoubleArray()
        return RigidTransform(Mat3(rotation.toDoubleArray()), Vec3(t[0], t[1], t[2]))
    }

    /** Converts [rotation] into an OpenCV Rodrigues (axis times angle) vector. The caller releases it. */
    private fun rodriguesVector(rotation: Mat3): Mat {
        val matrix = Mat(3, 3, CvType.CV_64F).apply { put(0, 0, *rotation.toRowMajor()) }
        val rvec = Mat()
        Calib3d.Rodrigues(matrix, rvec)
        matrix.release()
        return rvec
    }

    /**
     * Packs [matches] and [intrinsics] into the Mats OpenCV's PnP functions expect, runs [solve], then releases them.
     * No distortion coefficients are passed because ARCore CPU-image intrinsics describe an undistorted pinhole camera.
     */
    private fun <T> withPnpInputs(
        intrinsics: Intrinsics,
        matches: List<PointMatch>,
        solve: (MatOfPoint3f, MatOfPoint2f, Mat, MatOfDouble) -> T,
    ): T {
        val objectPoints = MatOfPoint3f(*matches.map { Point3(it.worldPoint.x, it.worldPoint.y, it.worldPoint.z) }.toTypedArray())
        val imagePoints = MatOfPoint2f(*matches.map { Point(it.pixel.u, it.pixel.v) }.toTypedArray())
        val cameraMatrix = cameraMatrix(intrinsics)
        // arcore cpu-image intrinsics describe an undistorted pinhole camera
        val noDistortion = MatOfDouble()
        try {
            return solve(objectPoints, imagePoints, cameraMatrix, noDistortion)
        } finally {
            objectPoints.release()
            imagePoints.release()
            cameraMatrix.release()
            noDistortion.release()
        }
    }
}
