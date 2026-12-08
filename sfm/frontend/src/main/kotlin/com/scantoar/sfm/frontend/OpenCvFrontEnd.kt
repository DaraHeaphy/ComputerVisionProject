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
) {
    @Suppress("unused") // Public statistics for front-end consumers.
    val pairAccepted: Boolean get() = matchesInConsistentTracks > 0

    @Suppress("unused")
    val fractionOfRatioTestMatchesConsistentWithCameraMotion: Float
        get() = if (matchesPassingRatioTest == 0) 0f else matchesConsistentWithCameraMotion.toFloat() / matchesPassingRatioTest
}

class FrontEndResultWithStatistics(
    val verifiedPairs: List<VerifiedPair>,
    @Suppress("unused") val statisticsPerKeyframePair: List<KeyframePairMatchingStatistics>,
    @Suppress("unused") val consistentTrackCount: Int,
)

/**
 * The [FrontEnd] that the back end calls. Each keyframe is matched only with the next few
 * keyframes in capture order, because neighbouring views overlap most.
 */
@Suppress("unused") // Public implementation for integration by the application.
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

        val detectedKeypointsPerKeyframe = keyframesInCaptureOrder.map { keyframe ->
            keypointDetector.detectKeypointsAndDescriptors(keyframe)
        }
        try {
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
                val keypointsInImageA = detectedKeypointsPerKeyframe[indexOfKeyframeA]
                val keypointsInImageB = detectedKeypointsPerKeyframe[indexOfKeyframeB]
                val matchesPassingRatioTest =
                    descriptorMatcher.findOneToOneRatioTestMatches(keypointsInImageA, keypointsInImageB)
                val matchesConsistentWithCameraMotion =
                    essentialMatrixVerifier.keepMatchesConsistentWithOneCameraMotion(
                        matchesPassingRatioTest,
                        keypointsInImageA, keyframesInCaptureOrder[indexOfKeyframeA].intrinsics,
                        keypointsInImageB, keyframesInCaptureOrder[indexOfKeyframeB].intrinsics,
                    )
                for (match in matchesConsistentWithCameraMotion) {
                    trackBuilder.recordVerifiedMatch(
                        KeypointObservation(keypointsInImageA.keyframeId, match.keypointIndexInImageA),
                        KeypointObservation(keypointsInImageB.keyframeId, match.keypointIndexInImageB),
                    )
                }
                verifiedKeyframePairs += VerifiedKeyframePair(
                    keypointsInImageA,
                    keypointsInImageB,
                    matchesConsistentWithCameraMotion,
                    matchesPassingRatioTest.size,
                )
                processedKeyframePairCount++
                reportProgressFraction(processedKeyframePairCount.toFloat() / maxOf(totalKeyframePairCount, 1))
            }
        }
        return verifiedKeyframePairs
    }

    private fun buildResultKeepingOnlyMatchesInConsistentTracks(
        verifiedKeyframePairs: List<VerifiedKeyframePair>,
        trackIdByObservation: Map<KeypointObservation, Int>,
    ): FrontEndResultWithStatistics {
        val verifiedPairsForBackEnd = ArrayList<VerifiedPair>()
        val statisticsPerKeyframePair = ArrayList<KeyframePairMatchingStatistics>()

        for (verifiedKeyframePair in verifiedKeyframePairs) {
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

            if (trackIdPerMatch.isNotEmpty()) {
                verifiedPairsForBackEnd += VerifiedPair(
                    keyframeA = keypointsInImageA.keyframeId,
                    keyframeB = keypointsInImageB.keyframeId,
                    pixelsA = matchedPixelCoordinatesInA.toFloatArray(),
                    pixelsB = matchedPixelCoordinatesInB.toFloatArray(),
                    trackIds = trackIdPerMatch.toIntArray(),
                )
            }
            statisticsPerKeyframePair += KeyframePairMatchingStatistics(
                keyframeIdA = keypointsInImageA.keyframeId,
                keyframeIdB = keypointsInImageB.keyframeId,
                keypointCountInA = keypointsInImageA.keypointCount,
                keypointCountInB = keypointsInImageB.keypointCount,
                matchesPassingRatioTest = verifiedKeyframePair.matchesPassingRatioTestCount,
                matchesConsistentWithCameraMotion = verifiedKeyframePair.matchesConsistentWithCameraMotion.size,
                matchesInConsistentTracks = trackIdPerMatch.size,
            )
        }
        val consistentTrackCount = trackIdByObservation.values.toSet().size
        return FrontEndResultWithStatistics(verifiedPairsForBackEnd, statisticsPerKeyframePair, consistentTrackCount)
    }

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
