package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.RigidTransform
import com.scantoar.shared.Keyframe

/**
 * Mutable working state of one SfM run: a pose per registered keyframe and a 3D point per triangulated track.
 * Before metric alignment its scale is arbitrary.
 *
 * @property cameraFromWorldByKeyframe the pose of each keyframe by index, or null while it is unregistered.
 * @property pointsByTrackId the triangulated point of each track, keyed by track id.
 */
class SparseMap(val keyframes: List<Keyframe>, val tracks: List<Track>) {
    val cameraFromWorldByKeyframe: Array<RigidTransform?> = arrayOfNulls(keyframes.size)
    val pointsByTrackId = LinkedHashMap<Int, TriangulatedPoint>()

    /** How many keyframes have a pose. */
    val registeredCount get() = cameraFromWorldByKeyframe.count { it != null }

    /** True if the keyframe at [keyframeIndex] has a pose. */
    fun isRegistered(keyframeIndex: Int) = cameraFromWorldByKeyframe[keyframeIndex] != null

    /** The indices of every keyframe that has a pose, in order. */
    fun registeredKeyframeIndices() = keyframes.indices.filter(::isRegistered)

    /** The posed camera of a registered keyframe. Throws if the keyframe is not registered. */
    fun cameraFor(keyframeIndex: Int): PosedCamera = PosedCamera(
        keyframes[keyframeIndex].intrinsics,
        cameraFromWorldByKeyframe[keyframeIndex] ?: error("keyframe $keyframeIndex not registered"),
    )

    /** The observations of [track] that fall in registered keyframes, as views ready for triangulation. */
    fun viewsInRegisteredKeyframes(track: Track): List<View> =
        track.observations
            .filter { isRegistered(it.keyframeIndex) }
            .map { View(it.keyframeIndex, cameraFor(it.keyframeIndex), it.pixel) }

    /** The 2D-3D matches between a keyframe's observations and the points already in the map, used for PnP. */
    fun matchesToExistingPoints(keyframeIndex: Int): List<PointMatch> =
        tracks.mapNotNull { track ->
            val point = pointsByTrackId[track.id] ?: return@mapNotNull null
            val observation = track.observationIn(keyframeIndex) ?: return@mapNotNull null
            PointMatch(point.position, observation.pixel)
        }

    /** Triangulates every track that has no point yet but is seen by at least two registered keyframes. */
    fun triangulateTracksWithoutPoints(config: SfmConfig) {
        for (track in tracks) {
            if (track.id in pointsByTrackId) continue
            val views = viewsInRegisteredKeyframes(track)
            if (views.size < 2) continue
            Triangulation.triangulateDroppingWorstViews(track.id, views, config)?.let { pointsByTrackId[track.id] = it }
        }
    }

    /** Clears every pose and point, e.g. after a failed initialisation attempt. */
    fun reset() {
        cameraFromWorldByKeyframe.fill(null)
        pointsByTrackId.clear()
    }
}
