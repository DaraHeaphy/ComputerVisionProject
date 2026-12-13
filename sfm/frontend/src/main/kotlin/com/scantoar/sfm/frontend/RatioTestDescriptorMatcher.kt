package com.scantoar.sfm.frontend

import org.opencv.core.MatOfDMatch
import org.opencv.features2d.BFMatcher

/** A proposed correspondence between keypoint indices in image A and image B. */
internal data class KeypointMatch(
    val keypointIndexInImageA: Int,
    val keypointIndexInImageB: Int,
    /** Hamming distance for ORB descriptors, Euclidean distance for SIFT descriptors. */
    val descriptorDistance: Float,
)

/** Matches descriptors by brute force, keeping only unambiguous matches (Lowe's ratio test) and at most one match per keypoint in image B. */
internal class RatioTestDescriptorMatcher(private val parameters: FrontEndParameters = FrontEndParameters()) {
    /** Compares descriptors with the distance that suits the configured detector (Hamming for ORB, L2 for SIFT). */
    private val bruteForceMatcher: BFMatcher =
        BFMatcher.create(parameters.featureDetector.descriptorDistanceNorm, false)

    /**
     * Returns matches that pass the ratio test, with each image-B keypoint used once (its closest match wins).
     * Returns an empty list when either image has fewer than two keypoints.
     */
    fun findOneToOneRatioTestMatches(
        keypointsInImageA: DetectedKeypoints,
        keypointsInImageB: DetectedKeypoints,
    ): List<KeypointMatch> {
        val bothImagesHaveEnoughKeypointsForRatioTest = listOf(keypointsInImageA, keypointsInImageB)
            .all { detectedKeypoints -> detectedKeypoints.keypointCount >= NEAREST_CANDIDATES_PER_KEYPOINT }
        if (!bothImagesHaveEnoughKeypointsForRatioTest) return emptyList()
        require(listOf(keypointsInImageA, keypointsInImageB).all { it.detectorType == parameters.featureDetector }) {
            "Both images must use the ${parameters.featureDetector} detector this matcher was configured for"
        }
        val matchesPassingRatioTest = keepMatchesPassingLoweRatioTest(keypointsInImageA, keypointsInImageB)
        return keepOnlyClosestMatchPerKeypointInImageB(matchesPassingRatioTest)
    }

    /**
     * Lowe's ratio test: on repeating texture the nearest descriptor is barely better than the
     * runner-up, so that match is a guess. Keep it only when nearest < threshold * secondNearest.
     */
    private fun keepMatchesPassingLoweRatioTest(
        keypointsInImageA: DetectedKeypoints,
        keypointsInImageB: DetectedKeypoints,
    ): List<KeypointMatch> {
        val twoNearestCandidatesPerKeypointInA = ArrayList<MatOfDMatch>()
        bruteForceMatcher.knnMatch(
            keypointsInImageA.descriptors,
            keypointsInImageB.descriptors,
            twoNearestCandidatesPerKeypointInA,
            NEAREST_CANDIDATES_PER_KEYPOINT,
        )

        val nearestAndSecondNearestPerKeypointInA = try {
            twoNearestCandidatesPerKeypointInA.map { candidatesMat -> candidatesMat.toArray() }
        } finally {
            twoNearestCandidatesPerKeypointInA.forEach { candidatesMat -> candidatesMat.release() }
        }

        val matchesPassingRatioTest = ArrayList<KeypointMatch>()
        for (nearestAndSecondNearest in nearestAndSecondNearestPerKeypointInA) {
            if (nearestAndSecondNearest.size < NEAREST_CANDIDATES_PER_KEYPOINT) continue
            val nearestCandidate = nearestAndSecondNearest[0]
            val secondNearestCandidate = nearestAndSecondNearest[1]
            if (nearestCandidate.distance < parameters.loweRatioTestThreshold * secondNearestCandidate.distance) {
                matchesPassingRatioTest += KeypointMatch(
                    keypointIndexInImageA = nearestCandidate.queryIdx, // query = first argument of knnMatch
                    keypointIndexInImageB = nearestCandidate.trainIdx,
                    descriptorDistance = nearestCandidate.distance,
                )
            }
        }
        return matchesPassingRatioTest
    }

    /** Keeps, for each image-B keypoint, only the match with the smallest descriptor distance. */
    private fun keepOnlyClosestMatchPerKeypointInImageB(matches: List<KeypointMatch>): List<KeypointMatch> {
        val closestMatchByKeypointIndexInImageB = HashMap<Int, KeypointMatch>()
        for (match in matches) {
            val currentClosestMatch = closestMatchByKeypointIndexInImageB[match.keypointIndexInImageB]
            if (currentClosestMatch == null || match.descriptorDistance < currentClosestMatch.descriptorDistance) {
                closestMatchByKeypointIndexInImageB[match.keypointIndexInImageB] = match
            }
        }
        return closestMatchByKeypointIndexInImageB.values.sortedBy { match -> match.keypointIndexInImageA }
    }

    private companion object {
        const val NEAREST_CANDIDATES_PER_KEYPOINT = 2
    }
}
