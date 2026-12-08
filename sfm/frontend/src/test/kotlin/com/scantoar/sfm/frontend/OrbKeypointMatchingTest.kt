package com.scantoar.sfm.frontend

import java.io.File
import kotlin.math.hypot
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OrbKeypointMatchingTest {
    private val imageWidth = 960
    private val imageHeight = 720
    private val shiftRightPixels = 37.0
    private val shiftDownPixels = 21.0

    @BeforeTest
    fun loadOpenCvNativeLibrary() = nu.pattern.OpenCV.loadLocally()

    @Test
    fun ratioTestMatchesOfAShiftedImageMoveByTheShift() {
        val originalImage = SyntheticTestImages.createRandomShapesTextureInBgrOrder(imageWidth, imageHeight)
        val shiftedImage = SyntheticTestImages.shiftImageByPixels(originalImage, shiftRightPixels, shiftDownPixels)
        val keyframeA = SyntheticTestImages.convertBgrImageToKeyframe(originalImage, keyframeId = 10)
        val keyframeB = SyntheticTestImages.convertBgrImageToKeyframe(shiftedImage, keyframeId = 11)

        val keypointDetector = OrbKeypointDetector()
        val keypointsInImageA = keypointDetector.detectKeypointsAndDescriptors(keyframeA)
        val keypointsInImageB = keypointDetector.detectKeypointsAndDescriptors(keyframeB)
        val keypointMatches =
            RatioTestDescriptorMatcher().findOneToOneRatioTestMatches(keypointsInImageA, keypointsInImageB)

        // Keypoints found on ORB's coarser pyramid levels are only located to within a few pixels.
        val allowedPositionErrorPixels = 3.0
        val matchesAgreeingWithTheShift = keypointMatches.count { match ->
            val columnMovement =
                keypointsInImageB.pixelColumnOfKeypoint(match.keypointIndexInImageB) - keypointsInImageA.pixelColumnOfKeypoint(
                    match.keypointIndexInImageA
                )
            val rowMovement =
                keypointsInImageB.pixelRowOfKeypoint(match.keypointIndexInImageB) - keypointsInImageA.pixelRowOfKeypoint(
                    match.keypointIndexInImageA
                )
            hypot(columnMovement - shiftRightPixels, rowMovement - shiftDownPixels) < allowedPositionErrorPixels
        }
        println("matches: ${keypointMatches.size}, agreeing with the shift: $matchesAgreeingWithTheShift")
        assertTrue(keypointMatches.size >= 300, "only ${keypointMatches.size} matches")
        assertTrue(matchesAgreeingWithTheShift >= 0.95 * keypointMatches.size, "too many wrong matches")

        val keypointIndicesUsedInImageB = keypointMatches.map { match -> match.keypointIndexInImageB }
        assertEquals(
            keypointIndicesUsedInImageB.size,
            keypointIndicesUsedInImageB.toSet().size,
            "a keypoint in B is matched twice"
        )

        val matchImageFile = File("build/ratio-test-matches.png")
        matchImageFile.parentFile.mkdirs()
        val savedSuccessfully = MatchImageWriter.saveKeypointMatchesSideBySide(
            keyframeA, keypointsInImageA, keyframeB, keypointsInImageB, keypointMatches, matchImageFile.path,
        )
        assertTrue(savedSuccessfully && matchImageFile.length() > 0)

        keypointsInImageA.releaseNativeDescriptorMemory()
        keypointsInImageB.releaseNativeDescriptorMemory()
        originalImage.release()
        shiftedImage.release()
    }
}
