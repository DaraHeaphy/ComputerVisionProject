package com.scantoar.sfm.frontend

import com.scantoar.shared.VerifiedPair

/**
 * How many matches one keyframe pair kept at each filtering stage: ratio test, essential-matrix RANSAC and
 * track consistency. Used for the report's performance analysis.
 */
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
    /** The RANSAC inlier ratio among ratio-test matches, or 0 when no match passed the ratio test. */
    val fractionOfRatioTestMatchesConsistentWithCameraMotion: Float
        get() = if (matchesPassingRatioTest == 0) 0f
        else matchesConsistentWithCameraMotion.toFloat() / matchesPassingRatioTest
}

/** The verified pairs passed to the back end, plus per-pair statistics and the number of consistent tracks. */
class FrontEndResultWithStatistics(
    val verifiedPairs: List<VerifiedPair>,
    val statisticsPerKeyframePair: List<KeyframePairMatchingStatistics>,
    val consistentTrackCount: Int,
)
