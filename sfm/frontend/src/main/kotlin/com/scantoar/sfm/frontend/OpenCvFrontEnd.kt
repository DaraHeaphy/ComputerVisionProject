package com.scantoar.sfm.frontend

import com.scantoar.shared.FrontEnd
import com.scantoar.shared.Keyframe
import com.scantoar.shared.VerifiedPair

/**
 * Numbers about one image pair, for the "matching quality" test and the report.
 * Reading them left to right shows how many candidates each stage threw away.
 */
data class PairStats(
    val keyframeA: Int,
    val keyframeB: Int,
    /** ORB keypoints found in each image. */
    val keypointsA: Int,
    val keypointsB: Int,
    /** Matches that passed Lowe's ratio test (see DescriptorMatching.kt). */
    val ratioMatches: Int,
    /** Of those, matches that agree with the essential matrix (see EssentialVerification.kt). */
    val inliers: Int,
    /** Of those, matches whose track was not dropped as inconsistent. This is what Dara receives. */
    val trackedInliers: Int,
) {
    /** A pair is useful to the back end only if at least one correspondence survived. */
    val accepted: Boolean get() = trackedInliers > 0

    /** Share of ratio-test matches that RANSAC accepted. Low values mean little real overlap. */
    val inlierRatio: Float get() = if (ratioMatches == 0) 0f else inliers.toFloat() / ratioMatches
}

/** Everything [OpenCvFrontEnd.matchDetailed] produces. */
class FrontEndResult(val pairs: List<VerifiedPair>, val stats: List<PairStats>, val trackCount: Int)

/**
 * The SfM front end. For every image pair it runs four stages:
 *
 *   1. FeatureExtractor   find ORB keypoints + descriptors in each image (once per image)
 *   2. DescriptorMatcher  pair up similar descriptors, keep only confident matches
 *   3. EssentialVerifier  keep matches that fit one rigid camera motion (RANSAC)
 *   4. TrackBuilder       link matches across pairs into multi-view tracks
 *
 * It implements the [FrontEnd] interface, which is the seam Dara's Reconstructor calls.
 *
 * WHICH PAIRS?
 * Matching every image against every other is O(n^2). Photos are taken while
 * walking around the object, so image i overlaps most with images i+1, i+2, ...
 * We therefore only match each keyframe with its next [FrontEndParams.neighbours]
 * keyframes, which keeps the cost linear in the number of keyframes.
 */
class OpenCvFrontEnd(private val params: FrontEndParams = FrontEndParams()) : FrontEnd {
    private val extractor = FeatureExtractor(params)
    private val matcher = DescriptorMatcher(params)
    private val verifier = EssentialVerifier(params)

    override fun match(keyframes: List<Keyframe>): List<VerifiedPair> = matchDetailed(keyframes).pairs

    /** Inliers of one pair, remembered between the two passes below. */
    private class CheckedPair(
        val featuresA: Features,
        val featuresB: Features,
        val inliers: List<Match>,
        val ratioMatches: Int,
    )

    /**
     * Same as [match], but also returns per-pair statistics.
     * [onProgress] receives a value from 0 to 1 so the UI can show a progress bar.
     */
    fun matchDetailed(
        keyframes: List<Keyframe>,
        onProgress: (fraction: Float) -> Unit = {},
    ): FrontEndResult {
        require(keyframes.map { it.id }.toSet().size == keyframes.size) { "Keyframe ids must be unique" }

        // Stage 1: features for every keyframe, computed once and reused by every pair.
        val features = keyframes.map { extractor.extract(it) }

        // OpenCV Mats live in native (C++) memory that the Java garbage collector
        // does not see, so we must release them ourselves. `finally` runs even if
        // something below throws an exception.
        try {
            // ---- Pass 1: match and verify every neighbouring pair, feed the tracks ----
            val checkedPairs = ArrayList<CheckedPair>()
            val tracks = TrackBuilder()
            val totalPairs = countPairs(keyframes.size)
            var pairsDone = 0

            for (i in keyframes.indices) {
                val lastNeighbour = minOf(i + params.neighbours, keyframes.size - 1)
                for (j in i + 1..lastNeighbour) {
                    val featuresA = features[i]
                    val featuresB = features[j]

                    val matches = matcher.match(featuresA, featuresB)                 // stage 2
                    val inliers = verifier.inliers(                                    // stage 3
                        matches,
                        featuresA, keyframes[i].intrinsics,
                        featuresB, keyframes[j].intrinsics,
                    )
                    checkedPairs += CheckedPair(featuresA, featuresB, inliers, matches.size)

                    for (m in inliers) {                                                // stage 4 (input)
                        tracks.add(
                            Observation(featuresA.keyframeId, m.indexA),
                            Observation(featuresB.keyframeId, m.indexB),
                        )
                    }

                    pairsDone++
                    onProgress(pairsDone.toFloat() / maxOf(totalPairs, 1))
                }
            }

            // Tracks can only be finalised once ALL pairs have been added, because a
            // match found late (say between images 7 and 8) can join two groups that
            // were built early. That is why there is a second pass.
            val trackIdOf = tracks.build()

            // ---- Pass 2: turn each pair's inliers into the VerifiedPair Dara expects ----
            val pairs = ArrayList<VerifiedPair>()
            val stats = ArrayList<PairStats>()
            for (pair in checkedPairs) {
                val pixelsA = ArrayList<Float>()
                val pixelsB = ArrayList<Float>()
                val trackIds = ArrayList<Int>()

                for (m in pair.inliers) {
                    // If the track was dropped as inconsistent, there is no id: skip the match.
                    // (Both ends of a match are always in the same track, so looking up A is enough.)
                    val trackId = trackIdOf[Observation(pair.featuresA.keyframeId, m.indexA)] ?: continue

                    pixelsA += pair.featuresA.u(m.indexA)
                    pixelsA += pair.featuresA.v(m.indexA)
                    pixelsB += pair.featuresB.u(m.indexB)
                    pixelsB += pair.featuresB.v(m.indexB)
                    trackIds += trackId
                }

                if (trackIds.isNotEmpty()) {
                    pairs += VerifiedPair(
                        keyframeA = pair.featuresA.keyframeId,
                        keyframeB = pair.featuresB.keyframeId,
                        pixelsA = pixelsA.toFloatArray(), // laid out as u0, v0, u1, v1, ...
                        pixelsB = pixelsB.toFloatArray(),
                        trackIds = trackIds.toIntArray(),
                    )
                }
                stats += PairStats(
                    keyframeA = pair.featuresA.keyframeId,
                    keyframeB = pair.featuresB.keyframeId,
                    keypointsA = pair.featuresA.count,
                    keypointsB = pair.featuresB.count,
                    ratioMatches = pair.ratioMatches,
                    inliers = pair.inliers.size,
                    trackedInliers = trackIds.size,
                )
            }

            val trackCount = trackIdOf.values.toSet().size
            return FrontEndResult(pairs, stats, trackCount)
        } finally {
            for (f in features) f.release()
        }
    }

    /** How many (i, j) pairs the loops above will visit, for the progress bar. */
    private fun countPairs(keyframeCount: Int): Int {
        var total = 0
        for (i in 0 until keyframeCount) total += minOf(params.neighbours, keyframeCount - 1 - i)
        return total
    }
}
