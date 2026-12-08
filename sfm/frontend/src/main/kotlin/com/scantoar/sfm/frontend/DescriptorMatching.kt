package com.scantoar.sfm.frontend

import org.opencv.core.Core
import org.opencv.core.MatOfDMatch
import org.opencv.features2d.BFMatcher

/**
 * A candidate correspondence: keypoint [indexA] in image A looks like keypoint
 * [indexB] in image B. [distance] is the Hamming distance between their
 * descriptors (0 = identical, 256 = every bit different).
 *
 * "Candidate" because it has only been checked on appearance so far. The
 * [EssentialVerifier] later checks that it also makes geometric sense.
 */
data class Match(val indexA: Int, val indexB: Int, val distance: Float)

/**
 * Finds candidate matches between the keypoints of two images.
 *
 * For every keypoint in A we find its two most similar keypoints in B
 * (brute force: compare against all of them, which is fine for 2000 points).
 * Then two filters remove bad matches:
 *
 * 1. Lowe's ratio test. On a repeating pattern (a brick wall, a checkerboard)
 *    many keypoints in B look almost the same, so "the closest one" is a coin
 *    toss. We keep a match only if the best candidate is clearly better than
 *    the runner-up: best < loweRatio * secondBest.
 *
 * 2. One-to-one. Two different keypoints in A may both pick the same keypoint
 *    in B. A physical point can only be in one place, so only the closer of the
 *    two is kept. This also stops tracks from "forking" later on.
 */
class DescriptorMatcher(private val params: FrontEndParams = FrontEndParams()) {
    // NORM_HAMMING: ORB descriptors are bit strings, so distance = number of differing bits.
    private val matcher: BFMatcher = BFMatcher.create(Core.NORM_HAMMING, false)

    fun match(a: Features, b: Features): List<Match> {
        if (a.count < 2 || b.count < 2) return emptyList() // the ratio test needs two candidates

        // knnMatch with k = 2 gives, for each descriptor in A, its 2 nearest descriptors in B.
        val nearestTwo = ArrayList<MatOfDMatch>()
        matcher.knnMatch(a.descriptors, b.descriptors, nearestTwo, 2)

        // Filter 1: ratio test.
        val passedRatioTest = ArrayList<Match>()
        for (candidates in nearestTwo) {
            val pair = candidates.toArray()
            candidates.release()
            if (pair.size < 2) continue
            val best = pair[0]
            val secondBest = pair[1]
            if (best.distance < params.loweRatio * secondBest.distance) {
                // In OpenCV, queryIdx indexes the first argument (A) and trainIdx the second (B).
                passedRatioTest.add(Match(best.queryIdx, best.trainIdx, best.distance))
            }
        }

        // Filter 2: one-to-one. Remember the closest match for each keypoint in B.
        val bestForB = HashMap<Int, Match>()
        for (m in passedRatioTest) {
            val current = bestForB[m.indexB]
            if (current == null || m.distance < current.distance) {
                bestForB[m.indexB] = m
            }
        }
        return bestForB.values.sortedBy { it.indexA }
    }
}
