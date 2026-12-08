package com.scantoar.sfm.frontend

import com.scantoar.shared.Keyframe
import org.opencv.core.Mat
import org.opencv.core.MatOfKeyPoint
import org.opencv.features2d.ORB

/**
 * Keypoint `i` has its pixel position at `keypointPixelCoordinates[2*i]` (column) and
 * `[2*i + 1]` (row), the same flat layout as `VerifiedPair`, and its descriptor in row `i`
 * of [orbDescriptors].
 */
internal class DetectedKeypoints(
    val keyframeId: Int,
    val keypointPixelCoordinates: FloatArray,
    val orbDescriptors: Mat,
) {
    val keypointCount: Int get() = keypointPixelCoordinates.size / 2

    fun pixelColumnOfKeypoint(keypointIndex: Int): Float = keypointPixelCoordinates[2 * keypointIndex]

    fun pixelRowOfKeypoint(keypointIndex: Int): Float = keypointPixelCoordinates[2 * keypointIndex + 1]

    fun releaseNativeDescriptorMemory() = orbDescriptors.release()
}

internal class OrbKeypointDetector(parameters: FrontEndParameters = FrontEndParameters()) {
    private val orbDetector: ORB = ORB.create(parameters.maximumOrbKeypointsPerImage)

    /** The caller owns the returned descriptors and must call releaseNativeDescriptorMemory. */
    fun detectKeypointsAndDescriptors(keyframe: Keyframe): DetectedKeypoints {
        val orbDescriptors = Mat()
        try {
            val keypointPixelCoordinates = useMatsThenRelease {
                val grayImage = releaseLater(convertGrayPlaneToOpenCvMat(keyframe))
                val detectedKeypointsMat = releaseLater(MatOfKeyPoint())
                orbDetector.detectAndCompute(grayImage, releaseLater(Mat()), detectedKeypointsMat, orbDescriptors)
                convertKeypointsToFlatPixelCoordinates(detectedKeypointsMat)
            }
            return DetectedKeypoints(keyframe.id, keypointPixelCoordinates, orbDescriptors)
        } catch (detectionFailure: RuntimeException) {
            orbDescriptors.release()
            throw detectionFailure
        }
    }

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
