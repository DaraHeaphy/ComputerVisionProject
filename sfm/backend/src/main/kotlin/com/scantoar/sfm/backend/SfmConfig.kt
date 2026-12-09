package com.scantoar.sfm.backend

// defaults are the starting values from section 7 of the plan
data class SfmConfig(
    // too little displacement means too little parallax to recover depth
    val minInitialDisplacementPx: Double = 20.0,
    val essentialThresholdPx: Double = 1.0,
    val essentialConfidence: Double = 0.999,
    val maxReprojectionPx: Double = 2.0,
    // below this angle depth is too sensitive to pixel noise
    val minTriangulationAngleDeg: Double = 2.0,
    val minInitialPoints: Int = 30,
    val maxInitialPairAttempts: Int = 10,
    val pnpRansacThresholdPx: Double = 4.0,
    val pnpIterations: Int = 200,
    val pnpConfidence: Double = 0.99,
    val minPnpInliers: Int = 20,
    val refinePnp: Boolean = true,
    val refinementRounds: Int = 3,
    // rotation-only capture can leave degenerate points at the shared camera centre
    val minDepthMetres: Double = 0.05,
    val minRegisteredFraction: Double = 0.6,
    val maxAlignmentRmseMetres: Double = 0.03,
)
