package com.scantoar.sfm.frontend

data class FrontEndParameters(
    val featureDetector: FeatureDetectorType = FeatureDetectorType.ORB,
    val maximumKeypointsPerImage: Int = 2000,
    val loweRatioTestThreshold: Float = 0.75f,
    val laterKeyframesToMatchEachKeyframeWith: Int = 3,
    val ransacMaximumEpipolarErrorPixels: Double = 1.0,
    val ransacConfidence: Double = 0.999,
    val ransacMaximumIterations: Int = 1000,
    val minimumVerifiedMatchesToAcceptPair: Int = 30,
) {
    init {
        require(maximumKeypointsPerImage > 0) { "maximumKeypointsPerImage must be positive" }
        require(loweRatioTestThreshold > 0f && loweRatioTestThreshold <= 1f) {
            "loweRatioTestThreshold must be in (0, 1]"
        }
        require(laterKeyframesToMatchEachKeyframeWith >= 1) { "laterKeyframesToMatchEachKeyframeWith must be at least 1" }
        require(ransacMaximumEpipolarErrorPixels > 0.0) { "ransacMaximumEpipolarErrorPixels must be positive" }
        require(ransacConfidence > 0.0 && ransacConfidence < 1.0) { "ransacConfidence must be in (0, 1)" }
        require(ransacMaximumIterations > 0) { "ransacMaximumIterations must be positive" }
        require(minimumVerifiedMatchesToAcceptPair >= MATCHES_NEEDED_BY_FIVE_POINT_ALGORITHM) {
            "minimumVerifiedMatchesToAcceptPair must be at least $MATCHES_NEEDED_BY_FIVE_POINT_ALGORITHM"
        }
    }

    private companion object {
        const val MATCHES_NEEDED_BY_FIVE_POINT_ALGORITHM = 5
    }
}
