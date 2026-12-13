package com.scantoar.sfm.backend

/**
 * A cheap stand-in for bundle adjustment.
 *
 * Instead of optimising every pose and point jointly, it alternates between refining each camera pose
 * with the current points fixed and re-triangulating every point with the new poses fixed. This spreads
 * the drift from incremental registration over the whole trajectory instead of the last keyframes.
 */
class AlternatingRefiner(private val config: SfmConfig) {

    /**
     * Runs [SfmConfig.refinementRounds] rounds of pose refinement followed by re-triangulation, in place.
     *
     * @param map the sparse map to refine; its poses and points are replaced.
     * @param onProgress receives the fraction of rounds completed, from 0 to 1.
     */
    fun refine(map: SparseMap, onProgress: (Float) -> Unit = {}) {
        repeat(config.refinementRounds) { round ->
            onProgress(round.toFloat() / config.refinementRounds)
            refineEveryPose(map)
            retriangulateEveryTrack(map)
        }
        onProgress(1f)
    }

    /** Refines each registered pose with Levenberg-Marquardt against the points it already reprojects well. */
    private fun refineEveryPose(map: SparseMap) {
        for (keyframeIndex in map.registeredKeyframeIndices()) {
            val matches = consistentMatches(map, keyframeIndex)
            if (matches.size < config.minPnpInliers) continue
            val current = map.cameraFromWorldByKeyframe[keyframeIndex]!!
            OpenCvPose.refineWithLevenbergMarquardt(map.keyframes[keyframeIndex].intrinsics, current, matches)
                ?.let { map.cameraFromWorldByKeyframe[keyframeIndex] = it }
        }
    }

    /**
     * Returns the 2D-3D matches of a keyframe whose reprojection error is within the PnP RANSAC threshold.
     * Matches that are already far off would pull the pose towards outliers.
     */
    private fun consistentMatches(map: SparseMap, keyframeIndex: Int): List<PointMatch> {
        val camera = map.cameraFor(keyframeIndex)
        return map.matchesToExistingPoints(keyframeIndex).filter { match ->
            val error = PointChecks.reprojectionErrorPx(match.worldPoint, View(keyframeIndex, camera, match.pixel))
            error != null && error <= config.pnpRansacThresholdPx
        }
    }

    /** Discards every point and triangulates all tracks again from the refined poses. */
    private fun retriangulateEveryTrack(map: SparseMap) {
        map.pointsByTrackId.clear()
        map.triangulateTracksWithoutPoints(config)
    }
}
