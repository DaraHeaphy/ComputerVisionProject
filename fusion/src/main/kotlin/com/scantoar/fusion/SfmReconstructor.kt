package com.scantoar.fusion

import com.scantoar.sfm.backend.PointFilter
import com.scantoar.sfm.backend.SfmBackend
import com.scantoar.sfm.backend.SfmConfig
import com.scantoar.shared.FrontEnd
import com.scantoar.shared.Keyframe
import com.scantoar.shared.ReconstructionException
import com.scantoar.shared.ReconstructionReport
import com.scantoar.shared.ReconstructionResult
import com.scantoar.shared.Reconstructor
import com.scantoar.shared.ScanVolume
import com.scantoar.shared.ScannedModel
import java.util.concurrent.CancellationException

// extra numbers for logging and evaluation beyond the shared report
data class ReconstructionDiagnostics(
    // why arcore poses were used, null when sfm poses were kept
    val fallbackReason: String?,
    val verifiedPairs: Int,
    val sparsePointsBeforeCrop: Int,
    val medianReprojectionErrorPx: Double,
    val maxReprojectionErrorPx: Double,
    val densePoints: Int,
    val depthKeyframesUsed: Int,
    val droppedDepthObservations: Long,
    // wall-clock milliseconds per stage, in pipeline order
    val stageMillis: Map<String, Long>,
)

// a reconstruction result together with its diagnostics
class DetailedReconstruction(val result: ReconstructionResult, val diagnostics: ReconstructionDiagnostics)

// the team's reconstructor: matching, sfm, assembly, optional depth fusion and validation
// opencv must be loaded first (OpenCVLoader.initLocal() on android); pass depthFusion = null for sparse only
class SfmReconstructor(
    private val frontEnd: FrontEnd,
    private val sfmConfig: SfmConfig = SfmConfig(),
    private val depthFusion: DepthFusionConfig? = DepthFusionConfig(),
    private val belowPlaneToleranceMetres: Double = 0.0,
) : Reconstructor {

    // shared-contract entry point used by the app
    override fun reconstruct(
        keyframes: List<Keyframe>,
        volume: ScanVolume,
        onProgress: (stage: String, fraction: Float) -> Unit,
    ): ReconstructionResult = reconstructDetailed(keyframes, volume, onProgress).result

    // runs the pipeline and also returns diagnostics; unexpected errors become reconstruction exceptions
    fun reconstructDetailed(
        keyframes: List<Keyframe>,
        volume: ScanVolume,
        onProgress: (stage: String, fraction: Float) -> Unit = { _, _ -> },
    ): DetailedReconstruction {
        try {
            return run(keyframes, volume, onProgress)
        } catch (e: ReconstructionException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            throw ReconstructionException("Reconstruction failed: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    // the pipeline itself, timed per stage
    private fun run(
        keyframes: List<Keyframe>,
        volume: ScanVolume,
        onProgress: (String, Float) -> Unit,
    ): DetailedReconstruction {
        val start = System.nanoTime()
        val timings = LinkedHashMap<String, Long>()

        // runs one stage, stopping first if the worker thread was interrupted
        fun <T> stage(name: String, block: () -> T): T {
            if (Thread.currentThread().isInterrupted) throw CancellationException("Reconstruction cancelled")
            val t0 = System.nanoTime()
            return block().also { timings[name] = (System.nanoTime() - t0) / 1_000_000 }
        }

        val pairs = stage(STAGE_MATCH) {
            onProgress(STAGE_MATCH, 0f)
            frontEnd.match(keyframes).also { onProgress(STAGE_MATCH, 1f) }
        }
        val sparse = stage(STAGE_SFM) { SfmBackend(sfmConfig).reconstruct(keyframes, pairs, onProgress) }

        val sparsePoints = stage(STAGE_ASSEMBLE) {
            onProgress(STAGE_ASSEMBLE, 0f)
            ModelAssembler(belowPlaneToleranceMetres).assemble(sparse, volume).also { onProgress(STAGE_ASSEMBLE, 1f) }
        }
        if (sparsePoints.size == 0) {
            throw ReconstructionException("None of the ${sparse.points.size} reconstructed points lie inside the scan volume")
        }

        val dense = if (depthFusion != null && keyframes.any { it.depth != null }) {
            stage(STAGE_DEPTH) {
                DepthFusion(depthFusion).fuse(keyframes, sparse.cameraFromWorld, volume) { onProgress(STAGE_DEPTH, it) }
            }
        } else {
            null
        }

        val points = if (dense != null) sparsePoints + dense.points else sparsePoints
        val model = ScannedModel(points.positions, points.colors)
        stage(STAGE_VALIDATE) { ModelValidator.validate(model) }

        val errors = sparse.points.flatMap { p -> p.views.mapNotNull { PointFilter.reprojectionError(p.position, it) } }.sorted()
        val report = ReconstructionReport(
            poseSource = sparse.poseSource,
            registeredKeyframes = sparse.registeredKeyframes,
            totalKeyframes = keyframes.size,
            sparsePoints = sparsePoints.size,
            meanReprojectionErrorPx = sparse.meanReprojectionErrorPx.toFloat(),
            arAlignmentRmseMetres = sparse.alignmentRmseMetres?.toFloat(),
            processingMs = (System.nanoTime() - start) / 1_000_000,
        )
        val diagnostics = ReconstructionDiagnostics(
            fallbackReason = sparse.fallbackReason,
            verifiedPairs = pairs.size,
            sparsePointsBeforeCrop = sparse.points.size,
            medianReprojectionErrorPx = if (errors.isEmpty()) 0.0 else errors[errors.size / 2],
            maxReprojectionErrorPx = errors.lastOrNull() ?: 0.0,
            densePoints = dense?.points?.size ?: 0,
            depthKeyframesUsed = dense?.keyframesUsed ?: 0,
            droppedDepthObservations = dense?.droppedObservations ?: 0,
            stageMillis = timings,
        )
        return DetailedReconstruction(ReconstructionResult(model, report), diagnostics)
    }

    companion object {
        const val STAGE_MATCH = "Matching features"
        const val STAGE_SFM = "Structure from motion"
        const val STAGE_ASSEMBLE = "Assembling model"
        const val STAGE_DEPTH = "Fusing depth"
        const val STAGE_VALIDATE = "Validating model"
    }
}
