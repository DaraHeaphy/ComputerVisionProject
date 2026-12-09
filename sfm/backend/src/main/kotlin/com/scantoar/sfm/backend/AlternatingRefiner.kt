package com.scantoar.sfm.backend

// a cheap stand-in for bundle adjustment: alternately refining poses and points spreads the
// drift from incremental registration over the whole trajectory instead of the last keyframes
class AlternatingRefiner(private val config: SfmConfig) {

    fun refine(map: SparseMap, onProgress: (Float) -> Unit = {}) {
        repeat(config.refinementRounds) { round ->
            onProgress(round.toFloat() / config.refinementRounds)
            refineEveryPose(map)
            retriangulateEveryTrack(map)
        }
        onProgress(1f)
    }

    private fun refineEveryPose(map: SparseMap) {
        for (keyframeIndex in map.registeredKeyframeIndices()) {
            val matches = consistentMatches(map, keyframeIndex)
            if (matches.size < config.minPnpInliers) continue
            val current = map.cameraFromWorldByKeyframe[keyframeIndex]!!
            OpenCvPose.refineWithLevenbergMarquardt(map.keyframes[keyframeIndex].intrinsics, current, matches)
                ?.let { map.cameraFromWorldByKeyframe[keyframeIndex] = it }
        }
    }

    // matches already far off would pull the pose towards outliers
    private fun consistentMatches(map: SparseMap, keyframeIndex: Int): List<PointMatch> {
        val camera = map.cameraFor(keyframeIndex)
        return map.matchesToExistingPoints(keyframeIndex).filter { match ->
            val error = PointChecks.reprojectionErrorPx(match.worldPoint, View(keyframeIndex, camera, match.pixel))
            error != null && error <= config.pnpRansacThresholdPx
        }
    }

    private fun retriangulateEveryTrack(map: SparseMap) {
        map.pointsByTrackId.clear()
        map.triangulateTracksWithoutPoints(config)
    }
}
