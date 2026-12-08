package com.scantoar.sfm.backend

import com.scantoar.shared.Keyframe
import com.scantoar.shared.VerifiedPair
import kotlin.math.hypot

// one sighting of a track; keyframe is an index into the keyframe list
data class Observation(val keyframe: Int, val pixel: Pixel)

// one physical point seen in several keyframes, identified by the front end's track id
class Track(val id: Int, val observations: List<Observation>) {
    // the sighting in a keyframe, or null if not seen there
    fun observationIn(keyframe: Int): Observation? = observations.firstOrNull { it.keyframe == keyframe }
}

// builds multi-view tracks from verified pairs
object TrackBuilder {
    // two sightings closer than this in one keyframe count as the same keypoint
    private const val SAME_KEYPOINT_PX = 0.5

    // merges verified pairs into tracks, dropping inconsistent or single-view tracks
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
                addSighting(perKeyframe, a, pixelAt(pair.pixelsA, k), id, inconsistent)
                addSighting(perKeyframe, b, pixelAt(pair.pixelsB, k), id, inconsistent)
            }
        }

        return sightings.entries
            .filter { (id, obs) -> id !in inconsistent && obs.size >= 2 }
            .map { (id, obs) -> Track(id, obs.entries.sortedBy { it.key }.map { Observation(it.key, it.value) }) }
            .sortedBy { it.id }
    }

    // reads the k-th (u, v) pair from a packed pixel array
    private fun pixelAt(pixels: FloatArray, k: Int) = Pixel(pixels[2 * k].toDouble(), pixels[2 * k + 1].toDouble())

    // records a sighting, marking the track inconsistent on bad or conflicting pixels
    private fun addSighting(
        perKeyframe: MutableMap<Int, Pixel>,
        keyframe: Int,
        pixel: Pixel,
        id: Int,
        inconsistent: MutableSet<Int>,
    ) {
        if (!pixel.u.isFinite() || !pixel.v.isFinite()) {
            inconsistent += id
            return
        }
        val existing = perKeyframe[keyframe]
        if (existing == null) {
            perKeyframe[keyframe] = pixel
        } else if (hypot(existing.u - pixel.u, existing.v - pixel.v) > SAME_KEYPOINT_PX) {
            inconsistent += id
        }
    }
}
