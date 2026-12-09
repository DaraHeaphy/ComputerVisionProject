package com.scantoar.sfm.backend

class IncrementalMapper(private val config: SfmConfig) {

    // keyframes that cannot be registered are left out rather than failing the scan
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

    // next-best-view order: the keyframe that sees the most existing points
    private fun nextKeyframeToRegister(map: SparseMap, matchCountAtLastAttempt: IntArray): Pair<Int, List<PointMatch>>? =
        map.keyframes.indices
            .filterNot(map::isRegistered)
            .map { it to map.matchesToExistingPoints(it) }
            .filter { (index, matches) -> matches.size >= config.minPnpInliers && matches.size > matchCountAtLastAttempt[index] }
            .maxByOrNull { (_, matches) -> matches.size }

    private fun estimatePose(map: SparseMap, keyframeIndex: Int, matches: List<PointMatch>) =
        OpenCvPose.solvePnpRansac(map.keyframes[keyframeIndex].intrinsics, matches, config)?.let { ransac ->
            if (!config.refinePnp) return@let ransac.cameraFromWorld
            OpenCvPose.refineWithLevenbergMarquardt(map.keyframes[keyframeIndex].intrinsics, ransac.cameraFromWorld, ransac.inliers)
        }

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
