package com.scantoar.sfm.frontend

import com.scantoar.shared.Keyframe
import com.scantoar.shared.VerifiedPair
import org.opencv.core.CvType
import java.io.File
import kotlin.math.hypot
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OpenCvFrontEndTest {
    private data class PixelPosition(val column: Float, val row: Float)

    private val laterKeyframesMatchedWithEachKeyframe = FrontEndParameters().laterKeyframesToMatchEachKeyframeWith
    private val firstKeyframeId = 10
    private val sidewaysStepMetres = 0.08
    private val yawStepRadians = -0.03
    private lateinit var scene: TexturedPosterScene

    @BeforeTest
    fun loadOpenCvAndCreateScene() {
        nu.pattern.OpenCV.loadLocally()
        scene = TexturedPosterScene()
    }

    @AfterTest
    fun releaseScene() = scene.releaseNativeTextureMemory()

    private fun homographyOfShot(shotIndex: Int) =
        scene.posterPixelToImagePixelHomography(sidewaysStepMetres * shotIndex, yawStepRadians * shotIndex)

    private fun renderShots(shotCount: Int): List<Keyframe> = (0 until shotCount).map { shotIndex ->
        scene.renderKeyframe(homographyOfShot(shotIndex), firstKeyframeId + shotIndex)
    }

    private val orbParameters = FrontEndParameters(featureDetector = FeatureDetectorType.ORB)
    private val siftParameters = FrontEndParameters(featureDetector = FeatureDetectorType.SIFT)

    @Test
    fun orbIsTheDefaultFeatureDetector() {
        assertEquals(FeatureDetectorType.ORB, FrontEndParameters().featureDetector)
    }

    @Test
    fun everyReturnedOrbCorrespondenceLandsOnTheTruePixelInTheOtherKeyframe() =
        assertEveryReturnedCorrespondenceLandsOnTheTruePixelInTheOtherKeyframe(orbParameters)

    @Test
    fun everyReturnedSiftCorrespondenceLandsOnTheTruePixelInTheOtherKeyframe() =
        assertEveryReturnedCorrespondenceLandsOnTheTruePixelInTheOtherKeyframe(siftParameters)

    @Test
    fun orbProducesBinaryDescriptorsAndSiftProducesFloatDescriptors() {
        val keyframe = renderShots(shotCount = 1).single()
        val expectedDescriptorTypeByDetector = mapOf(
            FeatureDetectorType.ORB to CvType.CV_8U, // compared by Hamming distance
            FeatureDetectorType.SIFT to CvType.CV_32F, // compared by Euclidean distance
        )
        for ((detectorType, expectedDescriptorType) in expectedDescriptorTypeByDetector) {
            val detectedKeypoints =
                KeypointDetector(FrontEndParameters(featureDetector = detectorType)).detectKeypointsAndDescriptors(
                    keyframe
                )
            try {
                assertEquals(expectedDescriptorType, detectedKeypoints.descriptors.depth(), "$detectorType descriptors")
                assertEquals(detectedKeypoints.keypointCount, detectedKeypoints.descriptors.rows())
            } finally {
                detectedKeypoints.releaseNativeDescriptorMemory()
            }
        }
    }

    @Test
    fun overlappingNeighboursAreAcceptedWithSift() {
        val statisticsPerKeyframePair =
            OpenCvFrontEnd(siftParameters).matchKeyframesWithStatistics(renderShots(shotCount = 3)).statisticsPerKeyframePair

        val consecutivePairStatistics =
            statisticsPerKeyframePair.filter { statistics -> statistics.keyframeIdB == statistics.keyframeIdA + 1 }
        for (statistics in consecutivePairStatistics) {
            assertTrue(statistics.pairAccepted, "$statistics should be accepted")
        }
    }

    @Test
    fun keyframesOfUnrelatedScenesProduceNoVerifiedPairWithSift() =
        assertKeyframesOfUnrelatedScenesProduceNoVerifiedPair(siftParameters)

    private fun assertEveryReturnedCorrespondenceLandsOnTheTruePixelInTheOtherKeyframe(parameters: FrontEndParameters) {
        val verifiedPairs = OpenCvFrontEnd(parameters).match(renderShots(shotCount = 4))

        val allowedPositionErrorPixels = 3.0 // keypoints on coarse pyramid levels are only this precise
        var correspondencesWithinAllowedError = 0
        var totalCorrespondences = 0
        for (verifiedPair in verifiedPairs) {
            val imageAPixelToImageBPixel = TexturedPosterScene.multiply3x3(
                homographyOfShot(verifiedPair.keyframeB - firstKeyframeId),
                TexturedPosterScene.invert3x3(homographyOfShot(verifiedPair.keyframeA - firstKeyframeId)),
            )
            for (correspondenceIndex in verifiedPair.trackIds.indices) {
                val truePixelInImageB = TexturedPosterScene.applyHomographyToPixel(
                    imageAPixelToImageBPixel,
                    verifiedPair.pixelsA[2 * correspondenceIndex].toDouble(),
                    verifiedPair.pixelsA[2 * correspondenceIndex + 1].toDouble(),
                )
                val positionErrorPixels = hypot(
                    truePixelInImageB.x - verifiedPair.pixelsB[2 * correspondenceIndex],
                    truePixelInImageB.y - verifiedPair.pixelsB[2 * correspondenceIndex + 1],
                )
                if (positionErrorPixels < allowedPositionErrorPixels) correspondencesWithinAllowedError++
                totalCorrespondences++
            }
        }
        println(
            "${parameters.featureDetector} correspondences within $allowedPositionErrorPixels px: " + "$correspondencesWithinAllowedError / $totalCorrespondences",
        )
        assertTrue(totalCorrespondences > 0)
        assertTrue(correspondencesWithinAllowedError >= 0.97 * totalCorrespondences)
    }

    @Test
    fun aTrackIdAlwaysNamesTheSamePixelWithinOneKeyframe() {
        val verifiedPairs = OpenCvFrontEnd().match(renderShots(shotCount = 4))

        val pixelByTrackIdAndKeyframeId = HashMap<Pair<Int, Int>, PixelPosition>()
        for (verifiedPair in verifiedPairs) {
            for (correspondenceIndex in verifiedPair.trackIds.indices) {
                val trackId = verifiedPair.trackIds[correspondenceIndex]
                for ((keyframeId, pixel) in pixelsOfCorrespondence(verifiedPair, correspondenceIndex)) {
                    val previouslySeenPixel = pixelByTrackIdAndKeyframeId.putIfAbsent(trackId to keyframeId, pixel)
                    assertTrue(
                        previouslySeenPixel == null || previouslySeenPixel == pixel,
                        "track $trackId forks in keyframe $keyframeId"
                    )
                }
            }
        }
        val trackIdsSeenInMoreThanTwoKeyframes = pixelByTrackIdAndKeyframeId.keys.groupBy { (trackId, _) -> trackId }
            .count { (_, keyframesOfTrack) -> keyframesOfTrack.size > 2 }
        assertTrue(trackIdsSeenInMoreThanTwoKeyframes > 0, "no track links more than two keyframes")
    }

    @Test
    fun overlappingNeighboursAreAcceptedAndEachKeyframeIsOnlyMatchedWithItsConfiguredNextNeighbours() {
        val keyframes = renderShots(shotCount = 5)

        val statisticsPerKeyframePair =
            OpenCvFrontEnd().matchKeyframesWithStatistics(keyframes).statisticsPerKeyframePair

        val matchedKeyframeIdPairs =
            statisticsPerKeyframePair.map { statistics -> statistics.keyframeIdA to statistics.keyframeIdB }
        val expectedKeyframeIdPairs = keyframes.indices.flatMap { indexOfA ->
            val indexOfLastNeighbour = minOf(indexOfA + laterKeyframesMatchedWithEachKeyframe, keyframes.lastIndex)
            (indexOfA + 1..indexOfLastNeighbour).map { indexOfB -> keyframes[indexOfA].id to keyframes[indexOfB].id }
        }
        assertEquals(expectedKeyframeIdPairs, matchedKeyframeIdPairs)

        val consecutivePairStatistics =
            statisticsPerKeyframePair.filter { statistics -> statistics.keyframeIdB == statistics.keyframeIdA + 1 }
        for (statistics in consecutivePairStatistics) {
            assertTrue(
                statistics.pairAccepted && statistics.matchesConsistentWithCameraMotion >= 100,
                "$statistics should be accepted"
            )
        }
    }

    @Test
    fun onlyAcceptedPairsWithEnoughMatchesAreReturned() {
        val keyframes = renderShots(shotCount = 5)
        val matchesInConsistentTracksPerPair =
            OpenCvFrontEnd().matchKeyframesWithStatistics(keyframes).statisticsPerKeyframePair.map { statistics -> statistics.matchesInConsistentTracks }
        val minimumVerifiedMatchesToAcceptPair =
            (matchesInConsistentTracksPerPair.min() + matchesInConsistentTracksPerPair.max() + 1) / 2

        val frontEndResult =
            OpenCvFrontEnd(FrontEndParameters(minimumVerifiedMatchesToAcceptPair = minimumVerifiedMatchesToAcceptPair)).matchKeyframesWithStatistics(
                keyframes
            )

        for (verifiedPair in frontEndResult.verifiedPairs) {
            assertTrue(verifiedPair.trackIds.size >= minimumVerifiedMatchesToAcceptPair)
        }
        val returnedKeyframeIdPairs =
            frontEndResult.verifiedPairs.map { verifiedPair -> verifiedPair.keyframeA to verifiedPair.keyframeB }
        val acceptedKeyframeIdPairs =
            frontEndResult.statisticsPerKeyframePair.filter { statistics -> statistics.pairAccepted }
                .map { statistics -> statistics.keyframeIdA to statistics.keyframeIdB }
        assertEquals(acceptedKeyframeIdPairs, returnedKeyframeIdPairs)
        assertTrue(acceptedKeyframeIdPairs.isNotEmpty())
        assertTrue(acceptedKeyframeIdPairs.size < frontEndResult.statisticsPerKeyframePair.size)
    }

    @Test
    fun parametersThatCannotWorkAreRefused() {
        assertFailsWith<IllegalArgumentException> { FrontEndParameters(maximumKeypointsPerImage = 0) }
        assertFailsWith<IllegalArgumentException> { FrontEndParameters(loweRatioTestThreshold = 1.5f) }
        assertFailsWith<IllegalArgumentException> { FrontEndParameters(laterKeyframesToMatchEachKeyframeWith = 0) }
        assertFailsWith<IllegalArgumentException> { FrontEndParameters(ransacConfidence = 1.0) }
        assertFailsWith<IllegalArgumentException> { FrontEndParameters(minimumVerifiedMatchesToAcceptPair = 4) }
    }

    @Test
    fun keyframesOfUnrelatedScenesProduceNoVerifiedPair() =
        assertKeyframesOfUnrelatedScenesProduceNoVerifiedPair(orbParameters)

    private fun assertKeyframesOfUnrelatedScenesProduceNoVerifiedPair(parameters: FrontEndParameters) {
        val keyframeOfPoster = renderShots(shotCount = 1).single()
        val unrelatedTexture = SyntheticTestImages.createRandomShapesTextureInBgrOrder(960, 720, randomSeed = 7)
        val keyframeOfUnrelatedScene = SyntheticTestImages.convertBgrImageToKeyframe(unrelatedTexture, keyframeId = 99)
        unrelatedTexture.release()

        val frontEndResult =
            OpenCvFrontEnd(parameters).matchKeyframesWithStatistics(listOf(keyframeOfPoster, keyframeOfUnrelatedScene))

        assertTrue(frontEndResult.verifiedPairs.isEmpty())
        assertFalse(frontEndResult.statisticsPerKeyframePair.single().pairAccepted)
    }

    @Test
    fun progressIsReportedInIncreasingStepsEndingAtOne() {
        val reportedProgressFractions = ArrayList<Float>()

        OpenCvFrontEnd().matchKeyframesWithStatistics(renderShots(shotCount = 3)) { progressFraction ->
            reportedProgressFractions += progressFraction
        }

        assertEquals(reportedProgressFractions.sorted(), reportedProgressFractions)
        assertEquals(1f, reportedProgressFractions.last())
    }

    @Test
    fun duplicateKeyframeIdsAreRefused() {
        val keyframe = renderShots(shotCount = 1).single()
        assertFailsWith<IllegalArgumentException> { OpenCvFrontEnd().match(listOf(keyframe, keyframe)) }
    }

    @Test
    fun matchImageOfAVerifiedPairIsSaved() {
        val keyframes = renderShots(shotCount = 2)
        val verifiedPair = OpenCvFrontEnd().match(keyframes).single()
        val matchImageFile = File("build/verified-matches.png")
        matchImageFile.parentFile.mkdirs()
        matchImageFile.delete()

        val savedSuccessfully = MatchImageWriter.saveMatchedPixelsSideBySide(
            keyframes[0], verifiedPair.pixelsA, keyframes[1], verifiedPair.pixelsB, matchImageFile.path,
        )

        assertTrue(savedSuccessfully && matchImageFile.length() > 0)
    }

    private fun pixelsOfCorrespondence(
        verifiedPair: VerifiedPair,
        correspondenceIndex: Int,
    ): List<Pair<Int, PixelPosition>> = listOf(
        verifiedPair.keyframeA to PixelPosition(
            verifiedPair.pixelsA[2 * correspondenceIndex], verifiedPair.pixelsA[2 * correspondenceIndex + 1],
        ),
        verifiedPair.keyframeB to PixelPosition(
            verifiedPair.pixelsB[2 * correspondenceIndex], verifiedPair.pixelsB[2 * correspondenceIndex + 1],
        ),
    )
}
