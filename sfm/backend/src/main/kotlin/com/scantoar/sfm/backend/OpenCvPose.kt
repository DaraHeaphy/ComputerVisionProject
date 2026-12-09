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

// a 3d point in the map and where a keyframe sees it
class PointMatch(val worldPoint: Vec3, val pixel: Pixel)

class PnpResult(val cameraFromWorld: RigidTransform, val inliers: List<PointMatch>)

// opencv's pnp solvers, wrapped so callers work with our types and never leak native memory
internal object OpenCvPose {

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

    fun cameraMatrix(k: Intrinsics): Mat = Mat(3, 3, CvType.CV_64F).apply {
        put(0, 0, k.fx.toDouble(), 0.0, k.cx.toDouble(), 0.0, k.fy.toDouble(), k.cy.toDouble(), 0.0, 0.0, 1.0)
    }

    fun rigidTransformFromRodrigues(rvec: Mat, tvec: Mat): RigidTransform {
        val rotation = Mat()
        try {
            Calib3d.Rodrigues(rvec, rotation)
            return rigidTransformFromRotationMatrix(rotation, tvec)
        } finally {
            rotation.release()
        }
    }

    fun rigidTransformFromRotationMatrix(rotation: Mat, tvec: Mat): RigidTransform {
        val t = tvec.toDoubleArray()
        return RigidTransform(Mat3(rotation.toDoubleArray()), Vec3(t[0], t[1], t[2]))
    }

    private fun rodriguesVector(rotation: Mat3): Mat {
        val matrix = Mat(3, 3, CvType.CV_64F).apply { put(0, 0, *rotation.toRowMajor()) }
        val rvec = Mat()
        Calib3d.Rodrigues(matrix, rvec)
        matrix.release()
        return rvec
    }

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
