package com.scantoar.sfm.frontend

import com.scantoar.shared.Keyframe
import org.opencv.core.Mat
import org.opencv.core.MatOfKeyPoint
import org.opencv.features2d.Feature2D

/**
 * Keypoint `i` has its pixel position at `keypointPixelCoordinates[2*i]` (column) and
 * `[2*i + 1]` (row), the same flat layout as `VerifiedPair`, and its descriptor in row `i`
 * of [descriptors]. The descriptor type depends on [detectorType]: 8-bit binary rows for ORB,
 * 32-bit float rows for SIFT.
 */
internal class DetectedKeypoints(
    val keyframeId: Int,
    val keypointPixelCoordinates: FloatArray,
    val descriptors: Mat,
    val detectorType: FeatureDetectorType,
) {
    val keypointCount: Int get() = keypointPixelCoordinates.size / 2

    /** The x (column) pixel coordinate of keypoint [keypointIndex]. */
    fun pixelColumnOfKeypoint(keypointIndex: Int): Float = keypointPixelCoordinates[2 * keypointIndex]

    /** The y (row) pixel coordinate of keypoint [keypointIndex]. */
    fun pixelRowOfKeypoint(keypointIndex: Int): Float = keypointPixelCoordinates[2 * keypointIndex + 1]

    /** Flat column, row, column, row ... coordinates of the given keypoints, in the order given. */
    fun collectPixelCoordinatesOfKeypoints(keypointIndices: List<Int>): FloatArray {
        val pixelCoordinates = FloatArray(keypointIndices.size * 2)
        for ((position, keypointIndex) in keypointIndices.withIndex()) {
            pixelCoordinates[2 * position] = pixelColumnOfKeypoint(keypointIndex)
            pixelCoordinates[2 * position + 1] = pixelRowOfKeypoint(keypointIndex)
        }
        return pixelCoordinates
    }

    /** Frees the descriptor Mat's native memory. The keypoints must not be matched afterwards. */
    fun releaseNativeDescriptorMemory() = descriptors.release()
}

/** Detects keypoints with the [FeatureDetectorType] chosen in [FrontEndParameters.featureDetector]. */
internal class KeypointDetector(parameters: FrontEndParameters = FrontEndParameters()) {
    private val detectorType: FeatureDetectorType = parameters.featureDetector
    private val openCvDetector: Feature2D = detectorType.createOpenCvDetector(parameters.maximumKeypointsPerImage)

    /** The caller owns the returned descriptors and must call releaseNativeDescriptorMemory. */
    fun detectKeypointsAndDescriptors(keyframe: Keyframe): DetectedKeypoints =
        releaseMatIfThrows(Mat()) { descriptors ->
            val keypointPixelCoordinates = useMatsThenRelease {
                val grayImage = releaseLater(convertGrayPlaneToOpenCvMat(keyframe))
                val detectedKeypointsMat = releaseLater(MatOfKeyPoint())
                openCvDetector.detectAndCompute(grayImage, releaseLater(Mat()), detectedKeypointsMat, descriptors)
                convertKeypointsToFlatPixelCoordinates(detectedKeypointsMat)
            }
            DetectedKeypoints(keyframe.id, keypointPixelCoordinates, descriptors, detectorType)
        }

    /** Copies the keypoint positions out of OpenCV's MatOfKeyPoint into a flat column, row array. */
    private fun convertKeypointsToFlatPixelCoordinates(detectedKeypointsMat: MatOfKeyPoint): FloatArray {
        val detectedKeypoints = detectedKeypointsMat.toArray()
        val keypointPixelCoordinates = FloatArray(detectedKeypoints.size * 2)
        for ((keypointIndex, keypoint) in detectedKeypoints.withIndex()) {
            keypointPixelCoordinates[2 * keypointIndex] = keypoint.pt.x.toFloat()
            keypointPixelCoordinates[2 * keypointIndex + 1] = keypoint.pt.y.toFloat()
        }
        return keypointPixelCoordinates
    }
}
