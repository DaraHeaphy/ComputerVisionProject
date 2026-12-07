package com.scantoar.sfm.backend

/** Tunable thresholds for the SfM back end. Defaults follow section 7 of the plan. */
data class SfmConfig(
    /** Initial pair must have median feature displacement above this, for parallax. */
    val minInitialDisplacementPx: Double = 20.0,
    /** RANSAC threshold when re-estimating the essential matrix of the initial pair. */
    val essentialThresholdPx: Double = 1.0,
    val essentialConfidence: Double = 0.999,
    /** A point is kept only if it reprojects within this in every view that keeps it. */
    val maxReprojectionPx: Double = 2.0,
    /** Largest angle between any two viewing rays of a point must exceed this. */
    val minTriangulationAngleDeg: Double = 2.0,
    /** Two-view initialisation fails below this many triangulated points. */
    val minInitialPoints: Int = 30,
    /** Initial pairs tried, best first, before SfM gives up. */
    val maxInitialPairAttempts: Int = 10,
    val pnpRansacThresholdPx: Double = 4.0,
    val pnpIterations: Int = 200,
    val pnpConfidence: Double = 0.99,
    val minPnpInliers: Int = 20,
    /** Levenberg-Marquardt refinement of each new pose on its PnP inliers. */
    val refinePnp: Boolean = true,
    /** Rounds of alternating pose refinement and re-triangulation after registration; 0 disables. */
    val refinementRounds: Int = 3,
    /**
     * Points closer than this to any observing camera are rejected once in the metric frame.
     * Guards against degenerate triangulations at a shared camera centre (rotation-only capture).
     */
    val minDepthMetres: Double = 0.05,
    /** Fall back to ARCore poses when fewer keyframes than this fraction register. */
    val minRegisteredFraction: Double = 0.6,
    /** Fall back to ARCore poses when SfM and ARCore camera centres disagree by more than this. */
    val maxAlignmentRmseMetres: Double = 0.03,
)
