package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.Rigid
import com.scantoar.shared.Keyframe
import com.scantoar.shared.PoseSource
import com.scantoar.shared.ReconstructionException
import com.scantoar.shared.VerifiedPair

/**
 * Sparse reconstruction in the metric AR world frame.
 * [cameraFromWorld] is null for keyframes that were not registered.
 */
class SparseReconstruction(
    val keyframes: List<Keyframe>,
    val cameraFromWorld: List<Rigid?>,
    val points: List<MapPoint>,
    val poseSource: PoseSource,
    val registeredKeyframes: Int,
    /** RMSE between aligned SfM and ARCore camera centres; null when ARCore poses were used. */
    val alignmentRmseMetres: Double?,
    /** Why the ARCore fallback was used, or null when SfM poses were kept. */
    val fallbackReason: String?,
) {
    /** Mean reprojection error over every view of every point, in pixels. */
    val meanReprojectionErrorPx: Double
        get() = points.flatMap { p -> p.views.mapNotNull { PointFilter.reprojectionError(p.position, it) } }
            .average().takeIf { it.isFinite() } ?: 0.0
}

/** Decision rule for abandoning SfM poses (plan section 7, step 5). */
object FallbackPolicy {
    /** Returns the reason to fall back, or null to keep the SfM result. */
    fun reason(registered: Int, total: Int, alignmentRmse: Double?, config: SfmConfig): String? = when {
        registered.toDouble() / total < config.minRegisteredFraction ->
            "$registered of $total keyframes registered, below the required %.0f%%".format(config.minRegisteredFraction * 100)
        alignmentRmse == null -> "SfM trajectory could not be aligned to ARCore"
        alignmentRmse > config.maxAlignmentRmseMetres ->
            "alignment RMSE %.3f m exceeds %.3f m".format(alignmentRmse, config.maxAlignmentRmseMetres)
        else -> null
    }
}

/**
 * SfM back end: two-view initialisation, incremental registration, metric alignment to the
 * ARCore trajectory, and the known-pose fallback. OpenCV must be loaded by the caller.
 */
class SfmBackend(private val config: SfmConfig = SfmConfig()) {

    /** @throws ReconstructionException when neither SfM nor the fallback yields any point. */
    fun reconstruct(
        keyframes: List<Keyframe>,
        pairs: List<VerifiedPair>,
        onProgress: (stage: String, fraction: Float) -> Unit = { _, _ -> },
    ): SparseReconstruction {
        if (keyframes.size < 2) throw ReconstructionException("Need at least two keyframes, got ${keyframes.size}")
        val tracks = TrackBuilder.build(keyframes, pairs)
        if (tracks.isEmpty()) throw ReconstructionException("No feature tracks span two keyframes")

        val sfm = runSfm(keyframes, tracks, pairs, onProgress)
        val registered = sfm?.registeredCount ?: 0
        val alignment = sfm?.let { align(it) }
        val reason = if (sfm == null) "two-view initialisation failed"
        else FallbackPolicy.reason(registered, keyframes.size, alignment?.second, config)

        onProgress(STAGE_ALIGN, 1f)
        if (reason == null) {
            val (sim, rmse) = alignment!!
            val poses = sfm.poses.map { it?.let(sim::transformPose) }
            val cameras = keyframes.indices.map { k -> poses[k]?.let { PosedCamera(keyframes[k].intrinsics, it) } }
            val points = sfm.points.values.map { p ->
                MapPoint(p.trackId, sim.apply(p.position), p.views.map { View(it.keyframe, cameras[it.keyframe]!!, it.pixel) })
            }.filter(::farEnoughFromCameras)
            if (points.isNotEmpty()) {
                return SparseReconstruction(keyframes, poses, points, PoseSource.SFM, registered, rmse, null)
            }
        }
        return knownPoses(keyframes, tracks, reason ?: "no SfM point passed the metric depth check", onProgress)
    }

    /** Metric-frame guard: every observing camera must see the point at least [SfmConfig.minDepthMetres] away. */
    private fun farEnoughFromCameras(p: MapPoint): Boolean =
        p.views.all { it.camera.toCamera(p.position).z >= config.minDepthMetres }

    private fun runSfm(
        keyframes: List<Keyframe>, tracks: List<Track>, pairs: List<VerifiedPair>,
        onProgress: (String, Float) -> Unit,
    ): SparseMap? {
        onProgress(STAGE_INIT, 0f)
        val map = SparseMap(keyframes, tracks)
        if (!TwoViewInitializer(config).initialize(map, pairs)) return null
        onProgress(STAGE_INIT, 1f)
        IncrementalMapper(config).run(map) { onProgress(STAGE_REGISTER, it) }
        if (config.refinementRounds > 0) AlternatingRefiner(config).run(map) { onProgress(STAGE_REFINE, it) }
        return map
    }

    /** Similarity from the SfM frame to the ARCore world, fitted on registered camera centres. */
    private fun align(map: SparseMap): Pair<Similarity, Double>? {
        val registered = map.keyframes.indices.filter { map.isRegistered(it) }
        val src = registered.map { map.camera(it).centre }
        val dst = registered.map { Rigid.fromColumnMajor(map.keyframes[it].arWorldFromCamera).t }
        val sim = Umeyama.fit(src, dst) ?: return null
        return sim to Umeyama.rmse(sim, src, dst)
    }

    /** Fallback: triangulate every track directly with ARCore poses. */
    private fun knownPoses(
        keyframes: List<Keyframe>, tracks: List<Track>, reason: String, onProgress: (String, Float) -> Unit,
    ): SparseReconstruction {
        val poses = keyframes.map { Rigid.fromColumnMajor(it.arWorldFromCamera).inverse() }
        val cameras = keyframes.indices.map { PosedCamera(keyframes[it].intrinsics, poses[it]) }
        val points = tracks.mapIndexedNotNull { i, track ->
            if (i % 64 == 0) onProgress(STAGE_FALLBACK, i.toFloat() / tracks.size)
            val views = track.observations.map { View(it.keyframe, cameras[it.keyframe], it.pixel) }
            Triangulation.triangulateRobust(track.id, views, config)?.takeIf(::farEnoughFromCameras)
        }
        if (points.isEmpty()) {
            throw ReconstructionException("No points could be triangulated ($reason; ARCore-pose fallback also failed)")
        }
        onProgress(STAGE_FALLBACK, 1f)
        return SparseReconstruction(keyframes, poses, points, PoseSource.ARCORE, keyframes.size, null, reason)
    }

    companion object {
        const val STAGE_INIT = "Initialising"
        const val STAGE_REGISTER = "Registering views"
        const val STAGE_REFINE = "Refining poses and points"
        const val STAGE_ALIGN = "Aligning to AR world"
        const val STAGE_FALLBACK = "Triangulating with ARCore poses"
    }
}
