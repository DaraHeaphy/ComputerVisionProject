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
internal class EssentialMatrixVerifier(private val parameters: FrontEndParameters = FrontEndParameters()) {

    /** Returns an empty list when fewer than the minimum number of matches survive, rejecting the pair. */
    fun keepMatchesConsistentWithOneCameraMotion(
        keypointMatches: List<KeypointMatch>,
        keypointsInImageA: DetectedKeypoints,
        cameraIntrinsicsOfImageA: Intrinsics,
        keypointsInImageB: DetectedKeypoints,
        cameraIntrinsicsOfImageB: Intrinsics,
    ): List<KeypointMatch> {
        if (keypointMatches.size < parameters.minimumVerifiedMatchesToAcceptPair) return emptyList()

        val normalisedPointsInImageA = keypointMatches.map { match ->
            convertPixelToNormalisedCameraPoint(keypointsInImageA, match.keypointIndexInImageA, cameraIntrinsicsOfImageA)
        }
        val normalisedPointsInImageB = keypointMatches.map { match ->
            convertPixelToNormalisedCameraPoint(keypointsInImageB, match.keypointIndexInImageB, cameraIntrinsicsOfImageB)
        }
        val inlierFlagPerMatch = findInlierFlagsWithRansacEssentialMatrix(
            normalisedPointsInImageA,
            normalisedPointsInImageB,
            averageFocalLengthOfBothCameras(cameraIntrinsicsOfImageA, cameraIntrinsicsOfImageB),
        )
        val matchesConsistentWithCameraMotion =
            keypointMatches.filterIndexed { matchIndex, _ -> inlierFlagPerMatch[matchIndex] }

        val pairHasEnoughVerifiedMatches =
            matchesConsistentWithCameraMotion.size >= parameters.minimumVerifiedMatchesToAcceptPair
        return if (pairHasEnoughVerifiedMatches) matchesConsistentWithCameraMotion else emptyList()
    }

    /** All false when OpenCV finds no essential matrix. */
    private fun findInlierFlagsWithRansacEssentialMatrix(
        normalisedPointsInImageA: List<Point>,
        normalisedPointsInImageB: List<Point>,
        averageFocalLengthPixels: Double,
    ): BooleanArray = useMatsThenRelease {
        // The points are already normalised, so the camera matrix passed to OpenCV is the identity,
        // and the pixel tolerance must be converted to normalised units by dividing by the focal length.
        val ransacMaximumErrorInNormalisedUnits = parameters.ransacMaximumEpipolarErrorPixels / averageFocalLengthPixels
        val inlierMaskFromOpenCv = releaseLater(Mat())
        val essentialMatrix = releaseLater(
            Calib3d.findEssentialMat(
                releaseLater(MatOfPoint2f(*normalisedPointsInImageA.toTypedArray())),
                releaseLater(MatOfPoint2f(*normalisedPointsInImageB.toTypedArray())),
                releaseLater(Mat.eye(3, 3, CvType.CV_64F)),
                Calib3d.RANSAC,
                parameters.ransacConfidence,
                ransacMaximumErrorInNormalisedUnits,
                parameters.ransacMaximumIterations,
                inlierMaskFromOpenCv,
            ),
        )

        val inlierFlagPerMatch = BooleanArray(normalisedPointsInImageA.size)
        if (!essentialMatrix.empty() && !inlierMaskFromOpenCv.empty()) {
            val inlierMaskBytes = ByteArray(normalisedPointsInImageA.size)
            inlierMaskFromOpenCv.get(0, 0, inlierMaskBytes)
            for (matchIndex in inlierFlagPerMatch.indices) {
                inlierFlagPerMatch[matchIndex] = inlierMaskBytes[matchIndex].toInt() != 0
            }
        }
        inlierFlagPerMatch
    }

    /** The mean of both cameras' fx and fy, used to turn the pixel RANSAC threshold into normalised units. */
    private fun averageFocalLengthOfBothCameras(
        cameraIntrinsicsOfImageA: Intrinsics,
        cameraIntrinsicsOfImageB: Intrinsics,
    ): Double {
        val sumOfFocalLengths = cameraIntrinsicsOfImageA.fx + cameraIntrinsicsOfImageA.fy +
            cameraIntrinsicsOfImageB.fx + cameraIntrinsicsOfImageB.fy
        return sumOfFocalLengths / 4.0
    }

    /** Removes the intrinsics from a keypoint's pixel: x = (column - cx) / fx, y = (row - cy) / fy. */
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
