package com.scantoar.sfm.frontend

import com.scantoar.shared.Keyframe
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfKeyPoint
import org.opencv.features2d.ORB

/**
 * The keypoints found in one keyframe.
 *
 * Keypoint number `i` is stored in two places that line up by index:
 *  - its pixel position is `pixels[2*i]` (u, the column) and `pixels[2*i + 1]` (v, the row);
 *  - its descriptor is row `i` of [descriptors].
 *
 * Pixels are kept in a flat FloatArray (u0, v0, u1, v1, ...) because that is the
 * layout the shared `VerifiedPair` contract uses.
 *
 * [descriptors] is an OpenCV `Mat`, which lives in native (C++) memory that the
 * Java garbage collector does not see. Call [release] when you are done with it.
 */
class Features(val keyframeId: Int, val pixels: FloatArray, val descriptors: Mat) {
    val count: Int get() = pixels.size / 2

    fun u(i: Int): Float = pixels[2 * i]
    fun v(i: Int): Float = pixels[2 * i + 1]

    fun release() = descriptors.release()
}

/**
 * Finds ORB keypoints in a keyframe and describes each one.
 *
 * How ORB works, in three steps:
 *  1. FAST corner detection: a pixel is a corner if a run of pixels on a small
 *     circle around it are all much brighter or all much darker than it.
 *  2. Orientation: the angle from the corner to the "centre of brightness" of its
 *     neighbourhood. Measuring the descriptor relative to this angle makes it
 *     rotation invariant, so the same corner matches even if the phone is tilted.
 *  3. Rotated BRIEF descriptor: 256 yes/no answers to "is pixel A brighter than
 *     pixel B?" for fixed pairs of pixels around the corner, packed into 32 bytes.
 *     Two descriptors are compared by Hamming distance: how many of the 256 bits differ.
 *
 * We use ORB rather than SIFT because it is fast enough for a phone and its
 * binary descriptors are very cheap to compare.
 */
class FeatureExtractor(params: FrontEndParams = FrontEndParams()) {
    private val orb: ORB = ORB.create(params.orbFeatures)

    fun extract(keyframe: Keyframe): Features {
        val image = grayMat(keyframe)
        val keypoints = MatOfKeyPoint()
        val descriptors = Mat()

        // The empty Mat() is the "mask": an empty mask means "search the whole image".
        orb.detectAndCompute(image, Mat(), keypoints, descriptors)

        val keypointArray = keypoints.toArray()
        val pixels = FloatArray(keypointArray.size * 2)
        for (i in keypointArray.indices) {
            pixels[2 * i] = keypointArray[i].pt.x.toFloat()
            pixels[2 * i + 1] = keypointArray[i].pt.y.toFloat()
        }

        image.release()
        keypoints.release()
        return Features(keyframe.id, pixels, descriptors)
    }
}

/**
 * Copies the keyframe's grey-scale bytes into an OpenCV image.
 *
 * `CV_8UC1` means "8-bit unsigned, 1 channel": one byte (0..255) per pixel.
 * Note that OpenCV's Mat constructor takes (rows, cols), i.e. (height, width).
 */
fun grayMat(keyframe: Keyframe): Mat {
    val w = keyframe.intrinsics.width
    val h = keyframe.intrinsics.height
    require(keyframe.gray.size == w * h) { "Keyframe ${keyframe.id}: gray plane has the wrong size" }
    val mat = Mat(h, w, CvType.CV_8UC1)
    mat.put(0, 0, keyframe.gray) // copy all bytes, starting at row 0, column 0
    return mat
}

/** Same as [grayMat] for the colour plane: `CV_8UC3` = 3 bytes per pixel, here in R, G, B order. */
fun rgbMat(keyframe: Keyframe): Mat {
    val w = keyframe.intrinsics.width
    val h = keyframe.intrinsics.height
    require(keyframe.rgb.size == w * h * 3) { "Keyframe ${keyframe.id}: rgb plane has the wrong size" }
    val mat = Mat(h, w, CvType.CV_8UC3)
    mat.put(0, 0, keyframe.rgb)
    return mat
}
