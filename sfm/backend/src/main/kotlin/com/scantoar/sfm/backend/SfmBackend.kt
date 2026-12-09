package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.RigidTransform
import com.scantoar.shared.Keyframe
import com.scantoar.shared.PoseSource
import com.scantoar.shared.ReconstructionException
import com.scantoar.shared.VerifiedPair

// sparse points and poses in the metric ar world; poses are null for unregistered keyframes
class SparseReconstruction(
    val keyframes: List<Keyframe>,
    val cameraFromWorld: List<RigidTransform?>,
    val points: List<TriangulatedPoint>,
    val poseSource: PoseSource,
    val registeredKeyframes: Int,
    val alignmentRmseMetres: Double?,
    val fallbackReason: String?,
) {
    val reprojectionErrorsPx: List<Double>
        get() = points.flatMap { point -> point.views.mapNotNull { PointChecks.reprojectionErrorPx(point.position, it) } }

    val meanReprojectionErrorPx: Double
        get() = reprojectionErrorsPx.average().takeIf { it.isFinite() } ?: 0.0
}

// opencv must be loaded before use
class SfmBackend(private val config: SfmConfig = SfmConfig()) {

    fun reconstruct(
        keyframes: List<Keyframe>,
        pairs: List<VerifiedPair>,
        onProgress: (stage: String, fraction: Float) -> Unit = { _, _ -> },
    ): SparseReconstruction {
        if (keyframes.size < 2) throw ReconstructionException("Need at least two keyframes, got ${keyframes.size}")
        val tracks = TrackBuilder.buildTracks(keyframes, pairs)
        if (tracks.isEmpty()) throw ReconstructionException("No feature tracks span two keyframes")

        val outcome = attemptSfm(keyframes, tracks, pairs, onProgress)
        onProgress(STAGE_ALIGN, 1f)
        return when (outcome) {
            is SfmOutcome.Accepted -> outcome.reconstruction
            is SfmOutcome.Rejected -> reconstructWithArCorePoses(keyframes, tracks, outcome.reason, onProgress)
        }
    }

    private sealed interface SfmOutcome {
        class Accepted(val reconstruction: SparseReconstruction) : SfmOutcome
        class Rejected(val reason: String) : SfmOutcome
    }

    private class TrajectoryFit(val similarity: Similarity, val rmseMetres: Double)

    private fun attemptSfm(
        keyframes: List<Keyframe>,
        tracks: List<Track>,
        pairs: List<VerifiedPair>,
        onProgress: (String, Float) -> Unit,
    ): SfmOutcome {
        val map = buildSfmMap(keyframes, tracks, pairs, onProgress) ?: return SfmOutcome.Rejected("two-view initialisation failed")
        val fit = fitToArCoreTrajectory(map)
        reasonToRejectSfm(map.registeredCount, keyframes.size, fit?.rmseMetres)?.let { return SfmOutcome.Rejected(it) }
        val reconstruction = inMetricArWorld(map, fit!!)
        if (reconstruction.points.isEmpty()) return SfmOutcome.Rejected("no SfM point passed the metric depth check")
        return SfmOutcome.Accepted(reconstruction)
    }

    private fun buildSfmMap(
        keyframes: List<Keyframe>,
        tracks: List<Track>,
        pairs: List<VerifiedPair>,
        onProgress: (String, Float) -> Unit,
    ): SparseMap? {
        onProgress(STAGE_INIT, 0f)
        val map = SparseMap(keyframes, tracks)
        if (!TwoViewInitializer(config).initializeFromBestPair(map, pairs)) return null
        onProgress(STAGE_INIT, 1f)
        IncrementalMapper(config).registerRemainingKeyframes(map) { onProgress(STAGE_REGISTER, it) }
        if (config.refinementRounds > 0) AlternatingRefiner(config).refine(map) { onProgress(STAGE_REFINE, it) }
        return map
    }

    // sfm has no scale of its own; matching its camera path to arcore's gives metres
    private fun fitToArCoreTrajectory(map: SparseMap): TrajectoryFit? {
        val registered = map.registeredKeyframeIndices()
        val sfmCentres = registered.map { map.cameraFor(it).centre }
        val arCoreCentres = registered.map { RigidTransform.fromColumnMajor(map.keyframes[it].arWorldFromCamera).translation }
        val similarity = Umeyama.fitSimilarity(sfmCentres, arCoreCentres) ?: return null
        return TrajectoryFit(similarity, Umeyama.rootMeanSquareError(similarity, sfmCentres, arCoreCentres))
    }

    private fun reasonToRejectSfm(registered: Int, total: Int, alignmentRmseMetres: Double?): String? = when {
        registered.toDouble() / total < config.minRegisteredFraction ->
            "$registered of $total keyframes registered, below the required %.0f%%".format(config.minRegisteredFraction * 100)
        alignmentRmseMetres == null -> "SfM trajectory could not be aligned to ARCore"
        alignmentRmseMetres > config.maxAlignmentRmseMetres ->
            "alignment RMSE %.3f m exceeds %.3f m".format(alignmentRmseMetres, config.maxAlignmentRmseMetres)
        else -> null
    }

    private fun inMetricArWorld(map: SparseMap, fit: TrajectoryFit): SparseReconstruction {
        val poses = map.cameraFromWorldByKeyframe.map { it?.let(fit.similarity::transformCameraPose) }
        val cameras = map.keyframes.indices.map { k -> poses[k]?.let { PosedCamera(map.keyframes[k].intrinsics, it) } }
        val points = map.pointsByTrackId.values
            .map { point ->
                val metricViews = point.views.map { View(it.keyframeIndex, cameras[it.keyframeIndex]!!, it.pixel) }
                TriangulatedPoint(point.trackId, fit.similarity.transform(point.position), metricViews)
            }
            .filter(::isFarEnoughFromEveryCamera)
        return SparseReconstruction(map.keyframes, poses, points, PoseSource.SFM, map.registeredCount, fit.rmseMetres, null)
    }

    private fun reconstructWithArCorePoses(
        keyframes: List<Keyframe>,
        tracks: List<Track>,
        reason: String,
        onProgress: (String, Float) -> Unit,
    ): SparseReconstruction {
        val poses = keyframes.map { RigidTransform.fromColumnMajor(it.arWorldFromCamera).inverse() }
        val cameras = keyframes.indices.map { PosedCamera(keyframes[it].intrinsics, poses[it]) }
        val points = tracks.mapIndexedNotNull { i, track ->
            if (i % PROGRESS_EVERY_N_TRACKS == 0) onProgress(STAGE_FALLBACK, i.toFloat() / tracks.size)
            val views = track.observations.map { View(it.keyframeIndex, cameras[it.keyframeIndex], it.pixel) }
            Triangulation.triangulateDroppingWorstViews(track.id, views, config)?.takeIf(::isFarEnoughFromEveryCamera)
        }
        if (points.isEmpty()) {
            throw ReconstructionException("No points could be triangulated ($reason; ARCore-pose fallback also failed)")
        }
        onProgress(STAGE_FALLBACK, 1f)
        return SparseReconstruction(keyframes, poses, points, PoseSource.ARCORE, keyframes.size, null, reason)
    }

    private fun isFarEnoughFromEveryCamera(point: TriangulatedPoint): Boolean =
        point.views.all { it.camera.toCameraFrame(point.position).z >= config.minDepthMetres }

    companion object {
        const val STAGE_INIT = "Initialising"
        const val STAGE_REGISTER = "Registering views"
        const val STAGE_REFINE = "Refining poses and points"
        const val STAGE_ALIGN = "Aligning to AR world"
        const val STAGE_FALLBACK = "Triangulating with ARCore poses"
        private const val PROGRESS_EVERY_N_TRACKS = 64
    }
}
