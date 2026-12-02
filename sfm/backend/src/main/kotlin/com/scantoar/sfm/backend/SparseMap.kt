package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.Rigid
import com.scantoar.shared.Keyframe

/**
 * Mutable state of an incremental reconstruction: a pose per registered keyframe and
 * a point per triangulated track. Poses are `cameraFromWorld` in the map's own frame,
 * which before metric alignment has arbitrary scale.
 */
class SparseMap(val keyframes: List<Keyframe>, val tracks: List<Track>) {
    val poses: Array<Rigid?> = arrayOfNulls(keyframes.size)
    /** Keyed by track id. */
    val points = LinkedHashMap<Int, MapPoint>()

    val registeredCount get() = poses.count { it != null }

    fun isRegistered(k: Int) = poses[k] != null

    fun camera(k: Int): PosedCamera = PosedCamera(keyframes[k].intrinsics, poses[k] ?: error("keyframe $k not registered"))

    /** Views of [track] in registered keyframes. */
    fun registeredViews(track: Track): List<View> =
        track.observations.filter { isRegistered(it.keyframe) }.map { View(it.keyframe, camera(it.keyframe), it.pixel) }

    fun clear() {
        poses.fill(null)
        points.clear()
    }
}
