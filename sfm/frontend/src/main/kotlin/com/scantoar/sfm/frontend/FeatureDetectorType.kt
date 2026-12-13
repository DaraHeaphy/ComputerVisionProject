package com.scantoar.sfm.frontend

import org.opencv.core.Core
import org.opencv.features2d.Feature2D

/**
 * The OpenCV keypoint detector and descriptor that the front end uses, chosen in [FrontEndParameters].
 *
 * Each detector produces a different kind of descriptor, and descriptors are only comparable with the
 * matching distance, so the detector and its [descriptorDistanceNorm] are kept together here.
 */
enum class FeatureDetectorType(internal val descriptorDistanceNorm: Int) {
    /** FAST corners with 256-bit binary BRIEF descriptors, compared by Hamming distance. Fast enough for a phone. */
    ORB(Core.NORM_HAMMING),

    /** Difference-of-Gaussians blobs with 128-float gradient-histogram descriptors, compared by Euclidean distance.
     *  Slower than ORB but more robust to changes of scale and viewpoint. */
    SIFT(Core.NORM_L2);

    /** Creates a new OpenCV detector of this type that keeps at most [maximumKeypointsPerImage] keypoints. */
    internal fun createOpenCvDetector(maximumKeypointsPerImage: Int): Feature2D = when (this) {
        ORB -> org.opencv.features2d.ORB.create(maximumKeypointsPerImage)
        SIFT -> org.opencv.features2d.SIFT.create(maximumKeypointsPerImage)
    }
}
