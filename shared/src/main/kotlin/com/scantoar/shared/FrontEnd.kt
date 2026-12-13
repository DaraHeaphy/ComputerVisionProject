package com.scantoar.shared

/**
 * Inlier correspondences for two keyframes. [pixelsA] and [pixelsB] contain
 * matching (u, v) pixel pairs in the same order, with one track ID per pair.
 */
class VerifiedPair(
    val keyframeA: Int,
    val keyframeB: Int,
    val pixelsA: FloatArray,
    val pixelsB: FloatArray,
    val trackIds: IntArray,
)

/** Feature matching between keyframes: the seam between the SfM front end and back end. */
fun interface FrontEnd {
    /** Blocking. Returns only pairs that passed geometric verification. */
    fun match(keyframes: List<Keyframe>): List<VerifiedPair>
}
