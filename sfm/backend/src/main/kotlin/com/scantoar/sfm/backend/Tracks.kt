package com.scantoar.sfm.backend

import com.scantoar.shared.Keyframe
import com.scantoar.shared.VerifiedPair

/** One sighting of a track in a keyframe. [keyframe] is an index into the keyframe list. */
data class Observation(val keyframe: Int, val pixel: Pixel)

/** A physical point seen in several keyframes, identified by the front end's track id. */
class Track(val id: Int, val observations: List<Observation>) {
    fun observationIn(keyframe: Int): Observation? = observations.firstOrNull { it.keyframe == keyframe }
}

object TrackBuilder {
    /** Two sightings in the same keyframe closer than this are treated as the same keypoint. */
    private const val SAME_KEYPOINT_PX = 0.5

    /**
     * Gathers the observations of every track id across all verified pairs.
     * Tracks that claim two different keypoints in the same keyframe are inconsistent and dropped,
     * as are tracks seen in fewer than two keyframes. Pairs naming unknown keyframe ids are ignored.
     */
    fun build(keyframes: List<Keyframe>, pairs: List<VerifiedPair>): List<Track> {
        val indexById = keyframes.withIndex().associate { (i, kf) -> kf.id to i }
        val sightings = HashMap<Int, MutableMap<Int, Pixel>>()
        val inconsistent = HashSet<Int>()

        for (pair in pairs) {
            val a = indexById[pair.keyframeA] ?: continue
            val b = indexById[pair.keyframeB] ?: continue
            require(pair.pixelsA.size == pair.pixelsB.size && pair.pixelsA.size == 2 * pair.trackIds.size) {
                "VerifiedPair ${pair.keyframeA}-${pair.keyframeB} has inconsistent array lengths"
            }
            for (k in pair.trackIds.indices) {
                val id = pair.trackIds[k]
                val perKeyframe = sightings.getOrPut(id) { HashMap() }
                addSighting(perKeyframe, a, Pixel(pair.pixelsA[2 * k].toDouble(), pair.pixelsA[2 * k + 1].toDouble()), id, inconsistent)
                addSighting(perKeyframe, b, Pixel(pair.pixelsB[2 * k].toDouble(), pair.pixelsB[2 * k + 1].toDouble()), id, inconsistent)
            }
        }

        return sightings.entries
            .filter { (id, obs) -> id !in inconsistent && obs.size >= 2 }
            .map { (id, obs) ->
                Track(id, obs.entries.sortedBy { it.key }.map { Observation(it.key, it.value) })
            }
            .sortedBy { it.id }
    }

    private fun addSighting(
        perKeyframe: MutableMap<Int, Pixel>, keyframe: Int, pixel: Pixel, id: Int, inconsistent: MutableSet<Int>,
    ) {
        if (!pixel.u.isFinite() || !pixel.v.isFinite()) {
            inconsistent += id
            return
        }
        val existing = perKeyframe[keyframe]
        if (existing == null) {
            perKeyframe[keyframe] = pixel
        } else if (kotlin.math.hypot(existing.u - pixel.u, existing.v - pixel.v) > SAME_KEYPOINT_PX) {
            inconsistent += id
        }
    }
}
