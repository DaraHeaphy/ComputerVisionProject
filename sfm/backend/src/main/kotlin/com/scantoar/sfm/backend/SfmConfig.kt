package com.scantoar.sfm.backend

/** Tuning parameters for the SfM back end. Defaults are the starting values from section 7 of the plan. */
data class SfmConfig(
    /** Minimum median pixel displacement for an initial pair; too little displacement means too little parallax to recover depth. */
    val minInitialDisplacementPx: Double = 20.0,
    /** RANSAC inlier threshold for the essential matrix, in pixels. */
    val essentialThresholdPx: Double = 1.0,
    /** RANSAC confidence for the essential matrix. */
    val essentialConfidence: Double = 0.999,
    /** Maximum reprojection error for a point to be accepted in a view, in pixels. */
    val maxReprojectionPx: Double = 2.0,
    /** Minimum angle between viewing rays; below this, depth is too sensitive to pixel noise. */
    val minTriangulationAngleDeg: Double = 2.0,
    /** Minimum number of points the two-view initialisation must triangulate. */
    val minInitialPoints: Int = 30,
    /** How many candidate pairs to try for initialisation before giving up. */
    val maxInitialPairAttempts: Int = 10,
    /** RANSAC inlier threshold for PnP, in pixels. */
    val pnpRansacThresholdPx: Double = 4.0,
    /** Maximum RANSAC iterations for PnP. */
    val pnpIterations: Int = 200,
    /** RANSAC confidence for PnP. */
    val pnpConfidence: Double = 0.99,
    /** Minimum number of PnP inliers to register a keyframe. */
    val minPnpInliers: Int = 20,
    /** Whether to refine each PnP pose with Levenberg-Marquardt. */
    val refinePnp: Boolean = true,
    /** Rounds of alternating pose and point refinement after registration; 0 disables it. */
    val refinementRounds: Int = 3,
    /** Minimum depth of a point in front of every camera; rotation-only capture can leave degenerate points at the shared camera centre. */
    val minDepthMetres: Double = 0.05,
    /** Minimum fraction of keyframes SfM must register, otherwise the ARCore fallback is used. */
    val minRegisteredFraction: Double = 0.6,
    /** Maximum RMSE of the SfM-to-ARCore trajectory fit, otherwise the ARCore fallback is used. */
    val maxAlignmentRmseMetres: Double = 0.03,
)
