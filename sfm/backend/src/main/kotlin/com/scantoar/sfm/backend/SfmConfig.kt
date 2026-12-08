package com.scantoar.sfm.backend

// tunable thresholds for the sfm back end, defaults from section 7 of the plan
data class SfmConfig(
    // initial pair needs a median feature displacement above this, for parallax
    val minInitialDisplacementPx: Double = 20.0,
    // ransac threshold when re-estimating the initial pair's essential matrix
    val essentialThresholdPx: Double = 1.0,
    val essentialConfidence: Double = 0.999,
    // a point must reproject within this in every view it keeps
    val maxReprojectionPx: Double = 2.0,
    // the widest angle between a point's viewing rays must reach this
    val minTriangulationAngleDeg: Double = 2.0,
    // two-view initialisation fails below this many points
    val minInitialPoints: Int = 30,
    // initial pairs tried, best first, before sfm gives up
    val maxInitialPairAttempts: Int = 10,
    val pnpRansacThresholdPx: Double = 4.0,
    val pnpIterations: Int = 200,
    val pnpConfidence: Double = 0.99,
    val minPnpInliers: Int = 20,
    // levenberg-marquardt refinement of each new pose
    val refinePnp: Boolean = true,
    // rounds of pose refinement and re-triangulation after registration, 0 disables
    val refinementRounds: Int = 3,
    // metric minimum depth; removes degenerate points at a shared camera centre
    val minDepthMetres: Double = 0.05,
    // fall back to arcore poses below this registered fraction
    val minRegisteredFraction: Double = 0.6,
    // fall back to arcore poses above this alignment rmse
    val maxAlignmentRmseMetres: Double = 0.03,
)
