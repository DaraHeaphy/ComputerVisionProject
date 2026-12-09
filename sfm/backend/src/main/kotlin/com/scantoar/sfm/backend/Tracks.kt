package com.scantoar.sfm.backend

import com.scantoar.shared.Keyframe
import com.scantoar.shared.VerifiedPair
import kotlin.math.hypot

data class Observation(val keyframeIndex: Int, val pixel: Pixel)

// one physical point, identified by the front end's track id, seen in several keyframes
class Track(val id: Int, val observations: List<Observation>) {
    fun observationIn(keyframeIndex: Int): Observation? = observations.firstOrNull { it.keyframeIndex == keyframeIndex }
}

// verified pairs name keyframes by id, but everything downstream works with list indices
fun keyframeIndexById(keyframes: List<Keyframe>): Map<Int, Int> =
    keyframes.withIndex().associate { (index, keyframe) -> keyframe.id to index }

object TrackBuilder {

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

    private fun requireConsistentLengths(pair: VerifiedPair) =
        require(pair.pixelsA.size == pair.pixelsB.size && pair.pixelsA.size == 2 * pair.trackIds.size) {
            "VerifiedPair ${pair.keyframeA}-${pair.keyframeB} has inconsistent array lengths"
        }

    private fun pixelAt(packedUv: FloatArray, index: Int) =
        Pixel(packedUv[2 * index].toDouble(), packedUv[2 * index + 1].toDouble())
}

private class TrackSightings {
    private val pixelByKeyframeByTrack = HashMap<Int, MutableMap<Int, Pixel>>()
    private val conflictedTracks = HashSet<Int>()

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
