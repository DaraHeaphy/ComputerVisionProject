package com.scantoar.sfm.backend

/**
 * Grows an initialised [SparseMap] one keyframe at a time (incremental SfM).
 *
 * Each step registers the unregistered keyframe that sees the most existing 3D points with PnP RANSAC,
 * attaches it to the points it observes and triangulates any track that now has two registered views.
 */
class IncrementalMapper(private val config: SfmConfig) {

    /**
     * Registers as many of the remaining keyframes as possible, in place.
     *
     * Keyframes that cannot be registered are left out rather than failing the scan.
     *
     * @param onProgress receives the fraction of keyframes registered so far, from 0 to 1.
     */
    fun registerRemainingKeyframes(map: SparseMap, onProgress: (Float) -> Unit = {}) {
        // a keyframe that failed is only worth retrying once it sees more points than before
        val matchCountAtLastAttempt = IntArray(map.keyframes.size) { -1 }
        map.triangulateTracksWithoutPoints(config)
        while (true) {
            onProgress(map.registeredCount.toFloat() / map.keyframes.size)
            val (keyframeIndex, matches) = nextKeyframeToRegister(map, matchCountAtLastAttempt) ?: break
            matchCountAtLastAttempt[keyframeIndex] = matches.size
            val cameraFromWorld = estimatePose(map, keyframeIndex, matches) ?: continue
            map.cameraFromWorldByKeyframe[keyframeIndex] = cameraFromWorld
            addNewKeyframeToExistingPoints(map, keyframeIndex)
            map.triangulateTracksWithoutPoints(config)
        }
        onProgress(map.registeredCount.toFloat() / map.keyframes.size)
    }

    /**
     * Picks the next keyframe in next-best-view order: the unregistered keyframe that sees the most existing points.
     * A keyframe that failed before is only retried once it sees more points than at its last attempt.
     *
     * @return the keyframe index and its 2D-3D matches, or null when no keyframe qualifies.
     */
    private fun nextKeyframeToRegister(map: SparseMap, matchCountAtLastAttempt: IntArray): Pair<Int, List<PointMatch>>? =
        map.keyframes.indices
            .filterNot(map::isRegistered)
            .map { it to map.matchesToExistingPoints(it) }
            .filter { (index, matches) -> matches.size >= config.minPnpInliers && matches.size > matchCountAtLastAttempt[index] }
            .maxByOrNull { (_, matches) -> matches.size }

    /** Estimates a keyframe's camera-from-world pose with PnP RANSAC, optionally refined with Levenberg-Marquardt; null on failure. */
    private fun estimatePose(map: SparseMap, keyframeIndex: Int, matches: List<PointMatch>) =
        OpenCvPose.solvePnpRansac(map.keyframes[keyframeIndex].intrinsics, matches, config)?.let { ransac ->
            if (!config.refinePnp) return@let ransac.cameraFromWorld
            OpenCvPose.refineWithLevenbergMarquardt(map.keyframes[keyframeIndex].intrinsics, ransac.cameraFromWorld, ransac.inliers)
        }

    /** Adds the newly registered keyframe as a view of every existing point it observes within the reprojection limit. */
    private fun addNewKeyframeToExistingPoints(map: SparseMap, keyframeIndex: Int) {
        val camera = map.cameraFor(keyframeIndex)
        for (track in map.tracks) {
            val point = map.pointsByTrackId[track.id] ?: continue
            val observation = track.observationIn(keyframeIndex) ?: continue
            val view = View(keyframeIndex, camera, observation.pixel)
            val error = PointChecks.reprojectionErrorPx(point.position, view) ?: continue
            if (error <= config.maxReprojectionPx) {
                map.pointsByTrackId[track.id] = TriangulatedPoint(track.id, point.position, point.views + view)
            }
        }
    }
}
