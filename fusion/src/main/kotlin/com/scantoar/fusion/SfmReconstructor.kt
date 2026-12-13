package com.scantoar.fusion

import com.scantoar.sfm.backend.SfmBackend
import com.scantoar.sfm.backend.SfmConfig
import com.scantoar.sfm.backend.SparseReconstruction
import com.scantoar.shared.FrontEnd
import com.scantoar.shared.Keyframe
import com.scantoar.shared.ReconstructionException
import com.scantoar.shared.ReconstructionReport
import com.scantoar.shared.ReconstructionResult
import com.scantoar.shared.Reconstructor
import com.scantoar.shared.ScanVolume
import com.scantoar.shared.ScannedModel
import com.scantoar.shared.VerifiedPair
import java.util.concurrent.CancellationException

/** Numbers for logging and the evaluation that the shared [ReconstructionReport] has no room for. */
data class ReconstructionDiagnostics(
    /** Why SfM was rejected and ARCore poses were used, or null when SfM poses were kept. */
    val fallbackReason: String?,
    val verifiedPairs: Int,
    val sparsePointsBeforeCrop: Int,
    val medianReprojectionErrorPx: Double,
    val maxReprojectionErrorPx: Double,
    val densePoints: Int,
    val depthKeyframesUsed: Int,
    val droppedDepthObservations: Long,
    val stageMillis: Map<String, Long>,
)

/** A reconstruction result together with its diagnostics. */
class DetailedReconstruction(val result: ReconstructionResult, val diagnostics: ReconstructionDiagnostics)

/**
 * The full reconstruction pipeline behind the app's [Reconstructor] interface:
 * feature matching, SfM, cropping to the scan volume, optional depth fusion and validation.
 *
 * OpenCV must be loaded first (OpenCVLoader.initLocal() on Android).
 *
 * @param depthFusion depth fusion settings, or null to produce a sparse model only.
 * @param belowPlaneToleranceMetres how far below the support plane a point may be and still be kept.
 */
class SfmReconstructor(
    private val frontEnd: FrontEnd,
    private val sfmConfig: SfmConfig = SfmConfig(),
    private val depthFusion: DepthFusionConfig? = DepthFusionConfig(),
    private val belowPlaneToleranceMetres: Double = 0.0,
) : Reconstructor {

    /** Runs the pipeline and returns only the result the app needs. See [reconstructWithDiagnostics]. */
    override fun reconstruct(
        keyframes: List<Keyframe>,
        volume: ScanVolume,
        onProgress: (stage: String, fraction: Float) -> Unit,
    ): ReconstructionResult = reconstructWithDiagnostics(keyframes, volume, onProgress).result

    /**
     * Runs the pipeline and also returns diagnostics.
     * The app only needs to catch reconstruction exceptions, so unexpected runtime errors are wrapped as one.
     *
     * @throws ReconstructionException when no valid, non-empty model can be produced.
     * @throws CancellationException when the worker thread is interrupted.
     */
    fun reconstructWithDiagnostics(
        keyframes: List<Keyframe>,
        volume: ScanVolume,
        onProgress: (stage: String, fraction: Float) -> Unit = { _, _ -> },
    ): DetailedReconstruction {
        try {
            return PipelineRun(keyframes, volume, onProgress).execute()
        } catch (e: ReconstructionException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            throw ReconstructionException("Reconstruction failed: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    /** The state of one pipeline run: its inputs, start time and per-stage timings. */
    private inner class PipelineRun(
        private val keyframes: List<Keyframe>,
        private val volume: ScanVolume,
        private val onProgress: (String, Float) -> Unit,
    ) {
        private val startNanos = System.nanoTime()
        private val stageMillis = LinkedHashMap<String, Long>()

        /**
         * Runs every stage in order and assembles the result and diagnostics.
         * The model's vertices are the sparse SfM points followed by the depth points, so depth triangle indices are offset by the sparse point count.
         */
        fun execute(): DetailedReconstruction {
            val pairs = timedStage(STAGE_MATCH) { matchFeatures() }
            val sparse = timedStage(STAGE_SFM) { SfmBackend(sfmConfig).reconstruct(keyframes, pairs, onProgress) }
            val sparseModel = timedStage(STAGE_ASSEMBLE) { assembleSparseModel(sparse) }
            val dense = densifyIfDepthAvailable(sparse)
            val points = if (dense != null) sparseModel + dense.points else sparseModel
            val depthTriangleIndices = dense?.triangleIndices
            // The final vertex array stores the original SfM points before the depth vertices.
            val modelTriangleIndices = depthTriangleIndices?.let { indices ->
                IntArray(indices.size) { index -> sparseModel.size + indices[index] }
            }
            val model = ScannedModel(points.positions, points.colors, indices = modelTriangleIndices)
            timedStage(STAGE_VALIDATE) { ModelValidator.requireValidModel(model) }
            return DetailedReconstruction(
                ReconstructionResult(model, report(sparse, sparseModel)),
                diagnostics(sparse, pairs, dense),
            )
        }

        /**
         * Runs [block] and records how long it took under [name].
         * The app cancels by interrupting the worker thread, so the interrupt flag is checked before each stage.
         */
        private fun <T> timedStage(name: String, block: () -> T): T {
            if (Thread.currentThread().isInterrupted) throw CancellationException("Reconstruction cancelled")
            val stageStart = System.nanoTime()
            return block().also { stageMillis[name] = (System.nanoTime() - stageStart) / 1_000_000 }
        }

        /** Asks the front end for verified keyframe pairs. */
        private fun matchFeatures(): List<VerifiedPair> {
            onProgress(STAGE_MATCH, 0f)
            return frontEnd.match(keyframes).also { onProgress(STAGE_MATCH, 1f) }
        }

        /** Crops and colours the sparse points; throws if none lies inside the scan volume. */
        private fun assembleSparseModel(sparse: SparseReconstruction): ColoredPoints {
            onProgress(STAGE_ASSEMBLE, 0f)
            val points = ModelAssembler(belowPlaneToleranceMetres).cropAndColourSparsePoints(sparse, volume)
            onProgress(STAGE_ASSEMBLE, 1f)
            if (points.size == 0) {
                throw ReconstructionException("None of the ${sparse.points.size} reconstructed points lie inside the scan volume")
            }
            return points
        }

        /** Runs depth fusion when it is enabled and at least one keyframe has depth; null otherwise. */
        private fun densifyIfDepthAvailable(sparse: SparseReconstruction): DepthFusion.Result? {
            if (depthFusion == null || keyframes.none { it.depth != null }) return null
            return timedStage(STAGE_DEPTH) {
                DepthFusion(depthFusion).fuse(keyframes, sparse.cameraFromWorld, volume) { onProgress(STAGE_DEPTH, it) }
            }
        }

        /** Fills the shared report the app shows to the user. */
        private fun report(sparse: SparseReconstruction, sparseModel: ColoredPoints) = ReconstructionReport(
            poseSource = sparse.poseSource,
            registeredKeyframes = sparse.registeredKeyframes,
            totalKeyframes = keyframes.size,
            sparsePoints = sparseModel.size,
            meanReprojectionErrorPx = sparse.meanReprojectionErrorPx.toFloat(),
            arAlignmentRmseMetres = sparse.alignmentRmseMetres?.toFloat(),
            processingMs = (System.nanoTime() - startNanos) / 1_000_000,
        )

        /** Collects reprojection error statistics, point counts and stage timings. */
        private fun diagnostics(sparse: SparseReconstruction, pairs: List<VerifiedPair>, dense: DepthFusion.Result?): ReconstructionDiagnostics {
            val errors = sparse.reprojectionErrorsPx.sorted()
            return ReconstructionDiagnostics(
                fallbackReason = sparse.fallbackReason,
                verifiedPairs = pairs.size,
                sparsePointsBeforeCrop = sparse.points.size,
                medianReprojectionErrorPx = if (errors.isEmpty()) 0.0 else errors[errors.size / 2],
                maxReprojectionErrorPx = errors.lastOrNull() ?: 0.0,
                densePoints = dense?.points?.size ?: 0,
                depthKeyframesUsed = dense?.keyframesUsed ?: 0,
                droppedDepthObservations = dense?.droppedObservations ?: 0,
                stageMillis = stageMillis,
            )
        }
    }

    companion object {
        const val STAGE_MATCH = "Matching features"
        const val STAGE_SFM = "Structure from motion"
        const val STAGE_ASSEMBLE = "Assembling model"
        const val STAGE_DEPTH = "Fusing depth"
        const val STAGE_VALIDATE = "Validating model"
    }
}
