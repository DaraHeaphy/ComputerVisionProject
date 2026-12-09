package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.RigidTransform
import com.scantoar.shared.Keyframe

// working state of an sfm run; before metric alignment its scale is arbitrary
class SparseMap(val keyframes: List<Keyframe>, val tracks: List<Track>) {
    val cameraFromWorldByKeyframe: Array<RigidTransform?> = arrayOfNulls(keyframes.size)
    val pointsByTrackId = LinkedHashMap<Int, TriangulatedPoint>()

    val registeredCount get() = cameraFromWorldByKeyframe.count { it != null }

    fun isRegistered(keyframeIndex: Int) = cameraFromWorldByKeyframe[keyframeIndex] != null

    fun registeredKeyframeIndices() = keyframes.indices.filter(::isRegistered)

    fun cameraFor(keyframeIndex: Int): PosedCamera = PosedCamera(
        keyframes[keyframeIndex].intrinsics,
        cameraFromWorldByKeyframe[keyframeIndex] ?: error("keyframe $keyframeIndex not registered"),
    )

    fun viewsInRegisteredKeyframes(track: Track): List<View> =
        track.observations
            .filter { isRegistered(it.keyframeIndex) }
            .map { View(it.keyframeIndex, cameraFor(it.keyframeIndex), it.pixel) }

    fun matchesToExistingPoints(keyframeIndex: Int): List<PointMatch> =
        tracks.mapNotNull { track ->
            val point = pointsByTrackId[track.id] ?: return@mapNotNull null
            val observation = track.observationIn(keyframeIndex) ?: return@mapNotNull null
            PointMatch(point.position, observation.pixel)
        }

    fun triangulateTracksWithoutPoints(config: SfmConfig) {
        for (track in tracks) {
            if (track.id in pointsByTrackId) continue
            val views = viewsInRegisteredKeyframes(track)
            if (views.size < 2) continue
            Triangulation.triangulateDroppingWorstViews(track.id, views, config)?.let { pointsByTrackId[track.id] = it }
        }
    }

    fun reset() {
        cameraFromWorldByKeyframe.fill(null)
        pointsByTrackId.clear()
    }
}
