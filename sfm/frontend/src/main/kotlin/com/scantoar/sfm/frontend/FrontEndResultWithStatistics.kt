package com.scantoar.sfm.frontend

import com.scantoar.shared.VerifiedPair

data class KeyframePairMatchingStatistics(
    val keyframeIdA: Int,
    val keyframeIdB: Int,
    val keypointCountInA: Int,
    val keypointCountInB: Int,
    val matchesPassingRatioTest: Int,
    val matchesConsistentWithCameraMotion: Int,
    val matchesInConsistentTracks: Int,
    val pairAccepted: Boolean,
) {
    val fractionOfRatioTestMatchesConsistentWithCameraMotion: Float
        get() = if (matchesPassingRatioTest == 0) 0f
        else matchesConsistentWithCameraMotion.toFloat() / matchesPassingRatioTest
}

class FrontEndResultWithStatistics(
    val verifiedPairs: List<VerifiedPair>,
    val statisticsPerKeyframePair: List<KeyframePairMatchingStatistics>,
    val consistentTrackCount: Int,
)
