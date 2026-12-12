package com.scantoar.sfm.frontend

import com.scantoar.shared.Keyframe

internal class VerifiedKeyframePair(
    val keypointsInImageA: DetectedKeypoints,
    val keypointsInImageB: DetectedKeypoints,
    val matchesConsistentWithCameraMotion: List<KeypointMatch>,
    val matchesPassingRatioTestCount: Int,
) {
    fun observationInImageA(match: KeypointMatch) =
        KeypointObservation(keypointsInImageA.keyframeId, match.keypointIndexInImageA)

    fun observationInImageB(match: KeypointMatch) =
        KeypointObservation(keypointsInImageB.keyframeId, match.keypointIndexInImageB)
}

/** Matches the descriptors of two keyframes, then keeps the matches that agree with one camera motion. */
internal class KeyframePairVerifier(
    private val descriptorMatcher: RatioTestDescriptorMatcher,
    private val essentialMatrixVerifier: EssentialMatrixVerifier,
) {
    fun matchAndVerifyOneKeyframePair(
        keyframeA: Keyframe,
        keypointsInImageA: DetectedKeypoints,
        keyframeB: Keyframe,
        keypointsInImageB: DetectedKeypoints,
    ): VerifiedKeyframePair {
        val matchesPassingRatioTest =
            descriptorMatcher.findOneToOneRatioTestMatches(keypointsInImageA, keypointsInImageB)
        val matchesConsistentWithCameraMotion = essentialMatrixVerifier.keepMatchesConsistentWithOneCameraMotion(
            matchesPassingRatioTest,
            keypointsInImageA, keyframeA.intrinsics,
            keypointsInImageB, keyframeB.intrinsics,
        )
        return VerifiedKeyframePair(
            keypointsInImageA,
            keypointsInImageB,
            matchesConsistentWithCameraMotion,
            matchesPassingRatioTest.size,
        )
    }
}
