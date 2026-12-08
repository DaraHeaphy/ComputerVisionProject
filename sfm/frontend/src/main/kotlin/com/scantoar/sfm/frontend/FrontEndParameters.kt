package com.scantoar.sfm.frontend

data class FrontEndParameters(
    val maximumOrbKeypointsPerImage: Int = 2000,
    val loweRatioTestThreshold: Float = 0.75f,
    val laterKeyframesToMatchEachKeyframeWith: Int = 3,
    val ransacMaximumEpipolarErrorPixels: Double = 1.0,
    val ransacConfidence: Double = 0.999,
    val ransacMaximumIterations: Int = 1000,
    val minimumVerifiedMatchesToAcceptPair: Int = 30,
)
