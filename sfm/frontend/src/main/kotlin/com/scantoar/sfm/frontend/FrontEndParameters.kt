package com.scantoar.sfm.frontend

data class FrontEndParameters(
    val maximumOrbKeypointsPerImage: Int = 2000,
    val loweRatioTestThreshold: Float = 0.75f,
)
