package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.Rigid
import com.scantoar.shared.Keyframe

// incremental reconstruction state: a pose per registered keyframe and a point per track
class SparseMap(val keyframes: List<Keyframe>, val tracks: List<Track>) {
    // cameraFromWorld per keyframe, null until registered
    val poses: Array<Rigid?> = arrayOfNulls(keyframes.size)

    // triangulated points keyed by track id
    val points = LinkedHashMap<Int, MapPoint>()

    val registeredCount get() = poses.count { it != null }

    // true once the keyframe has a pose
    fun isRegistered(k: Int) = poses[k] != null

    // the posed camera of a registered keyframe
    fun camera(k: Int): PosedCamera = PosedCamera(keyframes[k].intrinsics, poses[k] ?: error("keyframe $k not registered"))

    // views of a track in registered keyframes
    fun registeredViews(track: Track): List<View> =
        track.observations.filter { isRegistered(it.keyframe) }.map { View(it.keyframe, camera(it.keyframe), it.pixel) }

    // removes all poses and points
    fun clear() {
        poses.fill(null)
        points.clear()
    }
}
