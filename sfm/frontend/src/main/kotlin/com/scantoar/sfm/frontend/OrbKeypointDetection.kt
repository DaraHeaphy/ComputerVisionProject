package com.scantoar.sfm.frontend

import com.scantoar.shared.Keyframe
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfKeyPoint
import org.opencv.features2d.ORB

/**
 * Keypoint `i` has its pixel position at `keypointPixelCoordinates[2*i]` (column) and
 * `[2*i + 1]` (row), the same flat layout as `VerifiedPair`, and its descriptor in row `i`
 * of [orbDescriptors].
 */
class DetectedKeypoints(
    val keyframeId: Int,
    val keypointPixelCoordinates: FloatArray,
    val orbDescriptors: Mat,
) {
    val keypointCount: Int get() = keypointPixelCoordinates.size / 2

    fun pixelColumnOfKeypoint(keypointIndex: Int): Float = keypointPixelCoordinates[2 * keypointIndex]

    fun pixelRowOfKeypoint(keypointIndex: Int): Float = keypointPixelCoordinates[2 * keypointIndex + 1]

    // OpenCV Mats live in native memory that the garbage collector never frees.
    fun releaseNativeDescriptorMemory() = orbDescriptors.release()
}

class OrbKeypointDetector(parameters: FrontEndParameters = FrontEndParameters()) {
    private val orbDetector: ORB = ORB.create(parameters.maximumOrbKeypointsPerImage)

    fun detectKeypointsAndDescriptors(keyframe: Keyframe): DetectedKeypoints {
        val grayImage = convertGrayPlaneToOpenCvMat(keyframe)
        val searchWholeImageMask = Mat()
        val detectedKeypointsMat = MatOfKeyPoint()
        val orbDescriptors = Mat()
        try {
            orbDetector.detectAndCompute(grayImage, searchWholeImageMask, detectedKeypointsMat, orbDescriptors)
        } catch (detectionFailure: RuntimeException) {
            orbDescriptors.release()
            throw detectionFailure
        } finally {
            grayImage.release()
            searchWholeImageMask.release()
        }

        val detectedKeypoints = detectedKeypointsMat.toArray()
        detectedKeypointsMat.release()
        val keypointPixelCoordinates = FloatArray(detectedKeypoints.size * 2)
        for ((keypointIndex, keypoint) in detectedKeypoints.withIndex()) {
            keypointPixelCoordinates[2 * keypointIndex] = keypoint.pt.x.toFloat()
            keypointPixelCoordinates[2 * keypointIndex + 1] = keypoint.pt.y.toFloat()
        }
        return DetectedKeypoints(keyframe.id, keypointPixelCoordinates, orbDescriptors)
    }
}

fun convertGrayPlaneToOpenCvMat(keyframe: Keyframe): Mat {
    val imageWidth = keyframe.intrinsics.width
    val imageHeight = keyframe.intrinsics.height
    require(keyframe.gray.size == imageWidth * imageHeight) { "Keyframe ${keyframe.id}: gray plane has the wrong size" }
    val oneBytePerPixelImage = Mat(imageHeight, imageWidth, CvType.CV_8UC1) // OpenCV takes rows first
    oneBytePerPixelImage.put(0, 0, keyframe.gray)
    return oneBytePerPixelImage
}

fun convertRgbPlaneToOpenCvMat(keyframe: Keyframe): Mat {
    val imageWidth = keyframe.intrinsics.width
    val imageHeight = keyframe.intrinsics.height
    require(keyframe.rgb.size == imageWidth * imageHeight * 3) { "Keyframe ${keyframe.id}: rgb plane has the wrong size" }
    val threeBytesPerPixelImage = Mat(imageHeight, imageWidth, CvType.CV_8UC3)
    threeBytesPerPixelImage.put(0, 0, keyframe.rgb)
    return threeBytesPerPixelImage
}
