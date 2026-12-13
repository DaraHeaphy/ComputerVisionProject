package com.scantoar.sfm.backend

import com.scantoar.shared.Keyframe
import com.scantoar.shared.VerifiedPair
import kotlin.math.hypot

/** Where a track is seen: the keyframe's list index and the pixel position. */
data class Observation(val keyframeIndex: Int, val pixel: Pixel)

/** One physical point, identified by the front end's track id, and the keyframes it is seen in. */
class Track(val id: Int, val observations: List<Observation>) {
    /** This track's observation in the keyframe at [keyframeIndex], or null if it is not seen there. */
    fun observationIn(keyframeIndex: Int): Observation? = observations.firstOrNull { it.keyframeIndex == keyframeIndex }
}

/** Maps keyframe ids to list indices. Verified pairs name keyframes by id, but everything downstream works with list indices. */
fun keyframeIndexById(keyframes: List<Keyframe>): Map<Int, Int> =
    keyframes.withIndex().associate { (index, keyframe) -> keyframe.id to index }

/** Merges the per-pair correspondences from the front end into multi-view tracks. */
object TrackBuilder {

    /**
     * Collects every pair's correspondences by track id into tracks.
     * Pairs that mention keyframes we were not given are ignored, not fatal.
     *
     * @return tracks seen in at least two keyframes, without conflicting observations, sorted by id.
     * @throws IllegalArgumentException if a pair's pixel and track id arrays have inconsistent lengths.
     */
    fun buildTracks(keyframes: List<Keyframe>, pairs: List<VerifiedPair>): List<Track> {
        val indexById = keyframeIndexById(keyframes)
        val sightings = TrackSightings()
        for (pair in pairs) {
            // pairs that mention keyframes we were not given are ignored, not fatal
            val indexA = indexById[pair.keyframeA] ?: continue
            val indexB = indexById[pair.keyframeB] ?: continue
            requireConsistentLengths(pair)
            for (k in pair.trackIds.indices) {
                sightings.record(pair.trackIds[k], indexA, pixelAt(pair.pixelsA, k))
                sightings.record(pair.trackIds[k], indexB, pixelAt(pair.pixelsB, k))
            }
        }
        return sightings.consistentTracksSeenTwice()
    }

    /** Checks that a pair has two pixel coordinates per track id on each side. */
    private fun requireConsistentLengths(pair: VerifiedPair) =
        require(pair.pixelsA.size == pair.pixelsB.size && pair.pixelsA.size == 2 * pair.trackIds.size) {
            "VerifiedPair ${pair.keyframeA}-${pair.keyframeB} has inconsistent array lengths"
        }

    /** Reads the [index]th (u, v) pair from a packed u0, v0, u1, v1, ... array. */
    private fun pixelAt(packedUv: FloatArray, index: Int) =
        Pixel(packedUv[2 * index].toDouble(), packedUv[2 * index + 1].toDouble())
}

/** Accumulates where each track is seen and flags tracks with contradictory or invalid sightings. */
private class TrackSightings {
    private val pixelByKeyframeByTrack = HashMap<Int, MutableMap<Int, Pixel>>()
    private val conflictedTracks = HashSet<Int>()

    /**
     * Records that [trackId] is seen at [pixel] in the keyframe at [keyframeIndex].
     * A non-finite pixel, or a track claiming two different keypoints in one image, marks the track as conflicted.
     */
    fun record(trackId: Int, keyframeIndex: Int, pixel: Pixel) {
        if (!pixel.u.isFinite() || !pixel.v.isFinite()) {
            conflictedTracks += trackId
            return
        }
        val pixelByKeyframe = pixelByKeyframeByTrack.getOrPut(trackId) { HashMap() }
        val earlier = pixelByKeyframe.putIfAbsent(keyframeIndex, pixel) ?: return
        // a track claiming two different keypoints in one image is a matching error
        if (hypot(earlier.u - pixel.u, earlier.v - pixel.v) > SAME_KEYPOINT_TOLERANCE_PX) conflictedTracks += trackId
    }

    /** Builds tracks from every non-conflicted track id seen in at least two keyframes, sorted by id. */
    fun consistentTracksSeenTwice(): List<Track> =
        pixelByKeyframeByTrack.entries
            .filter { (trackId, pixelByKeyframe) -> trackId !in conflictedTracks && pixelByKeyframe.size >= 2 }
            .map { (trackId, pixelByKeyframe) ->
                Track(trackId, pixelByKeyframe.toSortedMap().map { (keyframe, pixel) -> Observation(keyframe, pixel) })
            }
            .sortedBy { it.id }

    private companion object {
        // the same keypoint reported by two pairs can differ by float rounding
        const val SAME_KEYPOINT_TOLERANCE_PX = 0.5
    }
}
