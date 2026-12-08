package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.Rigid
import com.scantoar.shared.Keyframe
import com.scantoar.shared.PoseSource
import com.scantoar.shared.ReconstructionException
import com.scantoar.shared.VerifiedPair

// sparse reconstruction in the metric ar world; poses are null for unregistered keyframes
class SparseReconstruction(
    val keyframes: List<Keyframe>,
    val cameraFromWorld: List<Rigid?>,
    val points: List<MapPoint>,
    val poseSource: PoseSource,
    val registeredKeyframes: Int,
    // sfm vs arcore camera-centre rmse, null when arcore poses were used
    val alignmentRmseMetres: Double?,
    // why the arcore fallback was used, null when sfm poses were kept
    val fallbackReason: String?,
) {
    // mean reprojection error over every view of every point, in pixels
    val meanReprojectionErrorPx: Double
        get() = points.flatMap { p -> p.views.mapNotNull { PointFilter.reprojectionError(p.position, it) } }
            .average().takeIf { it.isFinite() } ?: 0.0
}

// decides when to abandon sfm poses (plan section 7, step 5)
object FallbackPolicy {
    // the reason to fall back, or null to keep the sfm result
    fun reason(registered: Int, total: Int, alignmentRmse: Double?, config: SfmConfig): String? = when {
        registered.toDouble() / total < config.minRegisteredFraction ->
            "$registered of $total keyframes registered, below the required %.0f%%".format(config.minRegisteredFraction * 100)
        alignmentRmse == null -> "SfM trajectory could not be aligned to ARCore"
        alignmentRmse > config.maxAlignmentRmseMetres ->
            "alignment RMSE %.3f m exceeds %.3f m".format(alignmentRmse, config.maxAlignmentRmseMetres)
        else -> null
    }
}

// sfm back end: initialisation, registration, refinement, metric alignment and fallback
class SfmBackend(private val config: SfmConfig = SfmConfig()) {

    // reconstructs sparse points and poses; opencv must already be loaded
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
        val reason = if (sfm == null) {
            "two-view initialisation failed"
        } else {
            FallbackPolicy.reason(registered, keyframes.size, alignment?.second, config)
        }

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

    // true when every observing camera sees the point at least the minimum depth away
    private fun farEnoughFromCameras(p: MapPoint): Boolean =
        p.views.all { it.camera.toCamera(p.position).z >= config.minDepthMetres }

    // initialisation, registration and refinement; null if initialisation fails
    private fun runSfm(
        keyframes: List<Keyframe>,
        tracks: List<Track>,
        pairs: List<VerifiedPair>,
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

    // similarity from the sfm frame to the arcore world, fitted on camera centres
    private fun align(map: SparseMap): Pair<Similarity, Double>? {
        val registered = map.keyframes.indices.filter { map.isRegistered(it) }
        val src = registered.map { map.camera(it).centre }
        val dst = registered.map { Rigid.fromColumnMajor(map.keyframes[it].arWorldFromCamera).t }
        val sim = Umeyama.fit(src, dst) ?: return null
        return sim to Umeyama.rmse(sim, src, dst)
    }

    // fallback: triangulates every track directly with arcore poses
    private fun knownPoses(
        keyframes: List<Keyframe>,
        tracks: List<Track>,
        reason: String,
        onProgress: (String, Float) -> Unit,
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
