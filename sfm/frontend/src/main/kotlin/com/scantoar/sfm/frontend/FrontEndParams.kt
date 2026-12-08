package com.scantoar.sfm.frontend

/**
 * All the knobs of the SfM front end in one place.
 *
 * The defaults are the starting values from the project plan. If you change one
 * while tuning, write the new value and the reason in the README, because the
 * report has to say which settings produced its results.
 */
data class FrontEndParams(
    /**
     * How many ORB keypoints to look for in each image. More keypoints means more
     * chances to find matches on a plain-looking object, but matching gets slower.
     */
    val orbFeatures: Int = 2000,

    /**
     * Lowe's ratio test threshold (see [DescriptorMatcher]). A match is kept only if
     * its distance is less than `loweRatio` times the distance of the second-best
     * candidate. Lower = stricter (fewer but more reliable matches).
     */
    val loweRatio: Float = 0.75f,

    /**
     * Each keyframe is compared with this many of the keyframes captured right
     * after it. Neighbouring frames overlap the most, and comparing only neighbours
     * keeps the work proportional to the number of frames instead of its square.
     */
    val neighbours: Int = 3,

    /**
     * RANSAC tolerance in pixels (see [EssentialVerifier]): how far a match may lie
     * from the epipolar line and still count as agreeing with the model.
     */
    val ransacThresholdPx: Double = 1.0,

    /** How sure RANSAC should be that it found the best model (0.999 = 99.9%). */
    val ransacConfidence: Double = 0.999,

    /** A pair of images with fewer verified matches than this is thrown away. */
    val minInliers: Int = 30,
)
