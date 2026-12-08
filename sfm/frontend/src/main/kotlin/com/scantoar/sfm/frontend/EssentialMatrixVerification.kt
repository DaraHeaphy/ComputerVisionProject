package com.scantoar.sfm.frontend

import com.scantoar.shared.Intrinsics
import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point

/**
 * Keeps only the matches consistent with one rigid camera motion between the two images:
 * every correct match satisfies xB^T * E * xA = 0, where x = K^-1 * (column, row, 1) and E is
 * the essential matrix. RANSAC repeatedly fits E to 5 random matches and keeps the E that
 * most matches agree with; those agreeing matches are returned.
 */
class EssentialMatrixVerifier(private val parameters: FrontEndParameters = FrontEndParameters()) {

    /** Returns an empty list when fewer than the minimum number of matches survive, rejecting the pair. */
    fun keepMatchesConsistentWithOneCameraMotion(
        keypointMatches: List<KeypointMatch>,
        keypointsInImageA: DetectedKeypoints,
        cameraIntrinsicsOfImageA: Intrinsics,
        keypointsInImageB: DetectedKeypoints,
        cameraIntrinsicsOfImageB: Intrinsics,
    ): List<KeypointMatch> {
        if (keypointMatches.size < parameters.minimumVerifiedMatchesToAcceptPair) return emptyList()

        val normalisedPointsInImageA = MatOfPoint2f(
            *Array(keypointMatches.size) { matchIndex ->
                convertPixelToNormalisedCameraPoint(
                    keypointsInImageA, keypointMatches[matchIndex].keypointIndexInImageA, cameraIntrinsicsOfImageA,
                )
            },
        )
        val normalisedPointsInImageB = MatOfPoint2f(
            *Array(keypointMatches.size) { matchIndex ->
                convertPixelToNormalisedCameraPoint(
                    keypointsInImageB, keypointMatches[matchIndex].keypointIndexInImageB, cameraIntrinsicsOfImageB,
                )
            },
        )
        // The points are already normalised, so the camera matrix passed to OpenCV is the identity,
        // and the pixel tolerance must be converted to normalised units by dividing by the focal length.
        val identityCameraMatrix = Mat.eye(3, 3, CvType.CV_64F)
        val averageFocalLengthPixels =
            (cameraIntrinsicsOfImageA.fx + cameraIntrinsicsOfImageA.fy + cameraIntrinsicsOfImageB.fx + cameraIntrinsicsOfImageB.fy) / 4.0
        val ransacMaximumErrorInNormalisedUnits = parameters.ransacMaximumEpipolarErrorPixels / averageFocalLengthPixels
        val inlierFlagPerMatch = Mat()
        var essentialMatrix: Mat? = null

        val matchesConsistentWithCameraMotion = ArrayList<KeypointMatch>()
        try {
            essentialMatrix = Calib3d.findEssentialMat(
                normalisedPointsInImageA,
                normalisedPointsInImageB,
                identityCameraMatrix,
                Calib3d.RANSAC,
                parameters.ransacConfidence,
                ransacMaximumErrorInNormalisedUnits,
                parameters.ransacMaximumIterations,
                inlierFlagPerMatch,
            )
            if (!essentialMatrix.empty() && !inlierFlagPerMatch.empty()) {
                val inlierFlags = ByteArray(keypointMatches.size)
                inlierFlagPerMatch.get(0, 0, inlierFlags)
                for ((matchIndex, match) in keypointMatches.withIndex()) {
                    val matchIsInlier = inlierFlags[matchIndex].toInt() != 0
                    if (matchIsInlier) matchesConsistentWithCameraMotion += match
                }
            }
        } finally {
            listOfNotNull(
                normalisedPointsInImageA,
                normalisedPointsInImageB,
                identityCameraMatrix,
                inlierFlagPerMatch,
                essentialMatrix,
            ).forEach { nativeMat -> nativeMat.release() }
        }

        val pairHasEnoughVerifiedMatches =
            matchesConsistentWithCameraMotion.size >= parameters.minimumVerifiedMatchesToAcceptPair
        return if (pairHasEnoughVerifiedMatches) matchesConsistentWithCameraMotion else emptyList()
    }

    private fun convertPixelToNormalisedCameraPoint(
        detectedKeypoints: DetectedKeypoints,
        keypointIndex: Int,
        cameraIntrinsics: Intrinsics,
    ): Point {
        val normalisedX =
            (detectedKeypoints.pixelColumnOfKeypoint(keypointIndex) - cameraIntrinsics.cx) / cameraIntrinsics.fx
        val normalisedY =
            (detectedKeypoints.pixelRowOfKeypoint(keypointIndex) - cameraIntrinsics.cy) / cameraIntrinsics.fy
        return Point(normalisedX.toDouble(), normalisedY.toDouble())
    }
}
