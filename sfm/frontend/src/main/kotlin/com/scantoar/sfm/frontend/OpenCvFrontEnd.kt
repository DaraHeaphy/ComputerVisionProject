package com.scantoar.sfm.frontend

import com.scantoar.shared.FrontEnd
import com.scantoar.shared.Keyframe
import com.scantoar.shared.VerifiedPair

/**
 * The [FrontEnd] that the back end calls. Each keyframe is matched only with the next few
 * keyframes in capture order, because neighbouring views overlap most.
 */
class OpenCvFrontEnd(private val parameters: FrontEndParameters = FrontEndParameters()) : FrontEnd {
    /** Returns the verified pairs for the back end. See [matchKeyframesWithStatistics] for details. */
    override fun match(keyframes: List<Keyframe>): List<VerifiedPair> =
        matchKeyframesWithStatistics(keyframes).verifiedPairs

    /**
     * The OpenCV detector and matcher are not safe to share between threads, so each call creates its own.
     * That lets one OpenCvFrontEnd be used from several threads at once.
     */
    fun matchKeyframesWithStatistics(
        keyframesInCaptureOrder: List<Keyframe>,
        reportProgressFraction: (Float) -> Unit = {},
    ): FrontEndResultWithStatistics {
        val keyframeIds = keyframesInCaptureOrder.map { keyframe -> keyframe.id }
        require(keyframeIds.toSet().size == keyframeIds.size) { "Keyframe ids must be unique" }

        val keypointDetector = KeypointDetector(parameters)
        val keyframePairVerifier = KeyframePairVerifier(
            RatioTestDescriptorMatcher(parameters),
            EssentialMatrixVerifier(parameters),
        )
        val detectedKeypointsPerKeyframe = ArrayList<DetectedKeypoints>(keyframesInCaptureOrder.size)
        try {
            keyframesInCaptureOrder.mapTo(detectedKeypointsPerKeyframe) { keyframe ->
                keypointDetector.detectKeypointsAndDescriptors(keyframe)
            }
            val verifiedKeyframePairs = matchAndVerifyNeighbouringKeyframePairs(
                keyframesInCaptureOrder, detectedKeypointsPerKeyframe, keyframePairVerifier, reportProgressFraction,
            )
            val trackIdByObservation = assignTrackIdsToConsistentTracks(verifiedKeyframePairs)
            return buildResultKeepingOnlyMatchesInConsistentTracks(verifiedKeyframePairs, trackIdByObservation)
        } finally {
            detectedKeypointsPerKeyframe.forEach { detectedKeypoints -> detectedKeypoints.releaseNativeDescriptorMemory() }
        }
    }

    /** Matches and verifies every neighbouring pair, reporting progress after each one. */
    private fun matchAndVerifyNeighbouringKeyframePairs(
        keyframesInCaptureOrder: List<Keyframe>,
        detectedKeypointsPerKeyframe: List<DetectedKeypoints>,
        keyframePairVerifier: KeyframePairVerifier,
        reportProgressFraction: (Float) -> Unit,
    ): List<VerifiedKeyframePair> {
        val neighbouringKeyframeIndexPairs = listNeighbouringKeyframeIndexPairs(keyframesInCaptureOrder.size)
        return neighbouringKeyframeIndexPairs.mapIndexed { pairPosition, (indexOfKeyframeA, indexOfKeyframeB) ->
            val verifiedKeyframePair = keyframePairVerifier.matchAndVerifyOneKeyframePair(
                keyframesInCaptureOrder[indexOfKeyframeA], detectedKeypointsPerKeyframe[indexOfKeyframeA],
                keyframesInCaptureOrder[indexOfKeyframeB], detectedKeypointsPerKeyframe[indexOfKeyframeB],
            )
            reportProgressFraction((pairPosition + 1).toFloat() / neighbouringKeyframeIndexPairs.size)
            verifiedKeyframePair
        }
    }

    /** All index pairs (a, b) with a < b <= a + [FrontEndParameters.laterKeyframesToMatchEachKeyframeWith]. */
    private fun listNeighbouringKeyframeIndexPairs(keyframeCount: Int): List<Pair<Int, Int>> =
        (0 until keyframeCount).flatMap { indexOfKeyframeA ->
            val indexOfLastNeighbour =
                minOf(indexOfKeyframeA + parameters.laterKeyframesToMatchEachKeyframeWith, keyframeCount - 1)
            (indexOfKeyframeA + 1..indexOfLastNeighbour).map { indexOfKeyframeB -> indexOfKeyframeA to indexOfKeyframeB }
        }

    /** Runs after every pair is matched, because a late match can merge two earlier tracks. */
    private fun assignTrackIdsToConsistentTracks(
        verifiedKeyframePairs: List<VerifiedKeyframePair>,
    ): Map<KeypointObservation, Int> {
        val trackBuilder = KeypointTrackBuilder()
        for (verifiedKeyframePair in verifiedKeyframePairs) {
            for (match in verifiedKeyframePair.matchesConsistentWithCameraMotion) {
                trackBuilder.recordVerifiedMatch(
                    verifiedKeyframePair.observationInImageA(match),
                    verifiedKeyframePair.observationInImageB(match),
                )
            }
        }
        return trackBuilder.assignTrackIdsToConsistentTracks()
    }

    /**
     * Builds the back end's pairs from matches in consistent tracks and drops pairs left with fewer than
     * [FrontEndParameters.minimumVerifiedMatchesToAcceptPair] matches. Statistics are collected for every pair, accepted or not.
     */
    private fun buildResultKeepingOnlyMatchesInConsistentTracks(
        verifiedKeyframePairs: List<VerifiedKeyframePair>,
        trackIdByObservation: Map<KeypointObservation, Int>,
    ): FrontEndResultWithStatistics {
        val verifiedPairsForBackEnd = ArrayList<VerifiedPair>()
        val statisticsPerKeyframePair = ArrayList<KeyframePairMatchingStatistics>()

        for (verifiedKeyframePair in verifiedKeyframePairs) {
            val pairKeptInConsistentTracks =
                keepOnlyMatchesInConsistentTracks(verifiedKeyframePair, trackIdByObservation)
            val pairAccepted = pairKeptInConsistentTracks.trackIds.size >= parameters.minimumVerifiedMatchesToAcceptPair
            if (pairAccepted) verifiedPairsForBackEnd += pairKeptInConsistentTracks
            statisticsPerKeyframePair += collectPairStatistics(
                verifiedKeyframePair, pairKeptInConsistentTracks, pairAccepted,
            )
        }
        val consistentTrackCount = trackIdByObservation.values.toSet().size
        return FrontEndResultWithStatistics(verifiedPairsForBackEnd, statisticsPerKeyframePair, consistentTrackCount)
    }

    /** Converts one verified pair into a [VerifiedPair], keeping only matches whose track survived and tagging each with its track id. */
    private fun keepOnlyMatchesInConsistentTracks(
        verifiedKeyframePair: VerifiedKeyframePair,
        trackIdByObservation: Map<KeypointObservation, Int>,
    ): VerifiedPair {
        val matchesInConsistentTracks = ArrayList<KeypointMatch>()
        val trackIdPerMatch = ArrayList<Int>()
        for (match in verifiedKeyframePair.matchesConsistentWithCameraMotion) {
            // Both ends of a match always share a track, so looking up image A's end is enough.
            val trackId = trackIdByObservation[verifiedKeyframePair.observationInImageA(match)] ?: continue
            matchesInConsistentTracks += match
            trackIdPerMatch += trackId
        }
        val keypointsInImageA = verifiedKeyframePair.keypointsInImageA
        val keypointsInImageB = verifiedKeyframePair.keypointsInImageB
        return VerifiedPair(
            keyframeA = keypointsInImageA.keyframeId,
            keyframeB = keypointsInImageB.keyframeId,
            pixelsA = keypointsInImageA.collectPixelCoordinatesOfKeypoints(
                matchesInConsistentTracks.map(KeypointMatch::keypointIndexInImageA),
            ),
            pixelsB = keypointsInImageB.collectPixelCoordinatesOfKeypoints(
                matchesInConsistentTracks.map(KeypointMatch::keypointIndexInImageB),
            ),
            trackIds = trackIdPerMatch.toIntArray(),
        )
    }

    /** Records how many matches one pair kept at each stage. */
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
}
