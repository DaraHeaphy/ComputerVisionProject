package com.scantoar.sfm.frontend

import com.scantoar.shared.FrontEnd
import com.scantoar.shared.Keyframe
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
        get() = if (matchesPassingRatioTest == 0) 0f else matchesConsistentWithCameraMotion.toFloat() / matchesPassingRatioTest
}

class FrontEndResultWithStatistics(
    val verifiedPairs: List<VerifiedPair>,
    val statisticsPerKeyframePair: List<KeyframePairMatchingStatistics>,
    val consistentTrackCount: Int,
)

/**
 * The [FrontEnd] that the back end calls. Each keyframe is matched only with the next few
 * keyframes in capture order, because neighbouring views overlap most.
 */
class OpenCvFrontEnd(private val parameters: FrontEndParameters = FrontEndParameters()) : FrontEnd {
    private val keypointDetector = OrbKeypointDetector(parameters)
    private val descriptorMatcher = RatioTestDescriptorMatcher(parameters)
    private val essentialMatrixVerifier = EssentialMatrixVerifier(parameters)

    override fun match(keyframes: List<Keyframe>): List<VerifiedPair> =
        matchKeyframesWithStatistics(keyframes).verifiedPairs

    private class VerifiedKeyframePair(
        val keypointsInImageA: DetectedKeypoints,
        val keypointsInImageB: DetectedKeypoints,
        val matchesConsistentWithCameraMotion: List<KeypointMatch>,
        val matchesPassingRatioTestCount: Int,
    )

    fun matchKeyframesWithStatistics(
        keyframesInCaptureOrder: List<Keyframe>,
        reportProgressFraction: (Float) -> Unit = {},
    ): FrontEndResultWithStatistics {
        val keyframeIds = keyframesInCaptureOrder.map { keyframe -> keyframe.id }
        require(keyframeIds.toSet().size == keyframeIds.size) { "Keyframe ids must be unique" }

        val detectedKeypointsPerKeyframe = ArrayList<DetectedKeypoints>(keyframesInCaptureOrder.size)
        try {
            for (keyframe in keyframesInCaptureOrder) {
                detectedKeypointsPerKeyframe += keypointDetector.detectKeypointsAndDescriptors(keyframe)
            }
            val trackBuilder = KeypointTrackBuilder()
            val verifiedKeyframePairs = matchAndVerifyNeighbouringKeyframePairs(
                keyframesInCaptureOrder, detectedKeypointsPerKeyframe, trackBuilder, reportProgressFraction,
            )
            // Tracks can only be finalised after every pair is recorded: a late match can merge two earlier tracks.
            val trackIdByObservation = trackBuilder.assignTrackIdsToConsistentTracks()
            return buildResultKeepingOnlyMatchesInConsistentTracks(verifiedKeyframePairs, trackIdByObservation)
        } finally {
            detectedKeypointsPerKeyframe.forEach { detectedKeypoints -> detectedKeypoints.releaseNativeDescriptorMemory() }
        }
    }

    private fun matchAndVerifyNeighbouringKeyframePairs(
        keyframesInCaptureOrder: List<Keyframe>,
        detectedKeypointsPerKeyframe: List<DetectedKeypoints>,
        trackBuilder: KeypointTrackBuilder,
        reportProgressFraction: (Float) -> Unit,
    ): List<VerifiedKeyframePair> {
        val totalKeyframePairCount = countNeighbouringKeyframePairs(keyframesInCaptureOrder.size)
        var processedKeyframePairCount = 0
        val verifiedKeyframePairs = ArrayList<VerifiedKeyframePair>()

        for (indexOfKeyframeA in keyframesInCaptureOrder.indices) {
            val indexOfLastNeighbour = minOf(
                indexOfKeyframeA + parameters.laterKeyframesToMatchEachKeyframeWith,
                keyframesInCaptureOrder.lastIndex,
            )
            for (indexOfKeyframeB in indexOfKeyframeA + 1..indexOfLastNeighbour) {
                val verifiedKeyframePair = matchAndVerifyOneKeyframePair(
                    keyframesInCaptureOrder[indexOfKeyframeA], detectedKeypointsPerKeyframe[indexOfKeyframeA],
                    keyframesInCaptureOrder[indexOfKeyframeB], detectedKeypointsPerKeyframe[indexOfKeyframeB],
                )
                recordMatchesInTrackBuilder(verifiedKeyframePair, trackBuilder)
                verifiedKeyframePairs += verifiedKeyframePair
                processedKeyframePairCount++
                reportProgressFraction(processedKeyframePairCount.toFloat() / maxOf(totalKeyframePairCount, 1))
            }
        }
        return verifiedKeyframePairs
    }

    private fun matchAndVerifyOneKeyframePair(
        keyframeA: Keyframe,
        keypointsInImageA: DetectedKeypoints,
        keyframeB: Keyframe,
        keypointsInImageB: DetectedKeypoints,
    ): VerifiedKeyframePair {
        val matchesPassingRatioTest = descriptorMatcher.findOneToOneRatioTestMatches(keypointsInImageA, keypointsInImageB)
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

    private fun recordMatchesInTrackBuilder(verifiedKeyframePair: VerifiedKeyframePair, trackBuilder: KeypointTrackBuilder) {
        for (match in verifiedKeyframePair.matchesConsistentWithCameraMotion) {
            trackBuilder.recordVerifiedMatch(
                KeypointObservation(verifiedKeyframePair.keypointsInImageA.keyframeId, match.keypointIndexInImageA),
                KeypointObservation(verifiedKeyframePair.keypointsInImageB.keyframeId, match.keypointIndexInImageB),
            )
        }
    }

    private fun buildResultKeepingOnlyMatchesInConsistentTracks(
        verifiedKeyframePairs: List<VerifiedKeyframePair>,
        trackIdByObservation: Map<KeypointObservation, Int>,
    ): FrontEndResultWithStatistics {
        val verifiedPairsForBackEnd = ArrayList<VerifiedPair>()
        val statisticsPerKeyframePair = ArrayList<KeyframePairMatchingStatistics>()

        for (verifiedKeyframePair in verifiedKeyframePairs) {
            val pairKeptInConsistentTracks = keepOnlyMatchesInConsistentTracks(verifiedKeyframePair, trackIdByObservation)
            val pairAccepted = pairKeptInConsistentTracks.trackIds.size >= parameters.minimumVerifiedMatchesToAcceptPair
            if (pairAccepted) verifiedPairsForBackEnd += pairKeptInConsistentTracks
            statisticsPerKeyframePair += collectPairStatistics(verifiedKeyframePair, pairKeptInConsistentTracks, pairAccepted)
        }
        val consistentTrackCount = trackIdByObservation.values.toSet().size
        return FrontEndResultWithStatistics(verifiedPairsForBackEnd, statisticsPerKeyframePair, consistentTrackCount)
    }

    private fun keepOnlyMatchesInConsistentTracks(
        verifiedKeyframePair: VerifiedKeyframePair,
        trackIdByObservation: Map<KeypointObservation, Int>,
    ): VerifiedPair {
        val keypointsInImageA = verifiedKeyframePair.keypointsInImageA
        val keypointsInImageB = verifiedKeyframePair.keypointsInImageB
        val matchedPixelCoordinatesInA = ArrayList<Float>()
        val matchedPixelCoordinatesInB = ArrayList<Float>()
        val trackIdPerMatch = ArrayList<Int>()

        for (match in verifiedKeyframePair.matchesConsistentWithCameraMotion) {
            // Both ends of a match always share a track, so looking up image A's end is enough.
            val trackId = trackIdByObservation[
                KeypointObservation(keypointsInImageA.keyframeId, match.keypointIndexInImageA),
            ] ?: continue
            matchedPixelCoordinatesInA += keypointsInImageA.pixelColumnOfKeypoint(match.keypointIndexInImageA)
            matchedPixelCoordinatesInA += keypointsInImageA.pixelRowOfKeypoint(match.keypointIndexInImageA)
            matchedPixelCoordinatesInB += keypointsInImageB.pixelColumnOfKeypoint(match.keypointIndexInImageB)
            matchedPixelCoordinatesInB += keypointsInImageB.pixelRowOfKeypoint(match.keypointIndexInImageB)
            trackIdPerMatch += trackId
        }
        return VerifiedPair(
            keyframeA = keypointsInImageA.keyframeId,
            keyframeB = keypointsInImageB.keyframeId,
            pixelsA = matchedPixelCoordinatesInA.toFloatArray(),
            pixelsB = matchedPixelCoordinatesInB.toFloatArray(),
            trackIds = trackIdPerMatch.toIntArray(),
        )
    }

    private fun collectPairStatistics(
        verifiedKeyframePair: VerifiedKeyframePair,
        pairKeptInConsistentTracks: VerifiedPair,
        pairAccepted: Boolean,
    ) = KeyframePairMatchingStatistics(
        keyframeIdA = verifiedKeyframePair.keypointsInImageA.keyframeId,
        keyframeIdB = verifiedKeyframePair.keypointsInImageB.keyframeId,
        keypointCountInA = verifiedKeyframePair.keypointsInImageA.keypointCount,
        keypointCountInB = verifiedKeyframePair.keypointsInImageB.keypointCount,
        matchesPassingRatioTest = verifiedKeyframePair.matchesPassingRatioTestCount,
        matchesConsistentWithCameraMotion = verifiedKeyframePair.matchesConsistentWithCameraMotion.size,
        matchesInConsistentTracks = pairKeptInConsistentTracks.trackIds.size,
        pairAccepted = pairAccepted,
    )

    private fun countNeighbouringKeyframePairs(keyframeCount: Int): Int {
        var neighbouringKeyframePairCount = 0
        for (indexOfKeyframeA in 0 until keyframeCount) {
            neighbouringKeyframePairCount += minOf(
                parameters.laterKeyframesToMatchEachKeyframeWith, keyframeCount - 1 - indexOfKeyframeA
            )
        }
        return neighbouringKeyframePairCount
    }
}
