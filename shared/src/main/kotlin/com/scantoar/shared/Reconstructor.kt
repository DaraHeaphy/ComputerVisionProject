package com.scantoar.shared

/**
 * Geometry in object-local metres, with its origin at the bottom centre of
 * the scan volume. Vertices and optional normals are XYZ triples. Colours
 * are RGB triples in [0, 1]. Each triangle uses three vertex indices.
 * A null [indices] array represents a point cloud.
 */
class ScannedModel(
    val vertices: FloatArray,
    val colors: FloatArray,
    val indices: IntArray? = null,
    val normals: FloatArray? = null,
)

enum class PoseSource { SFM, ARCORE }

data class ReconstructionReport(
    val poseSource: PoseSource,
    val registeredKeyframes: Int,
    val totalKeyframes: Int,
    val sparsePoints: Int,
    val meanReprojectionErrorPx: Float,
    val arAlignmentRmseMetres: Float?, // Null when ARCore poses are used directly.
    val processingMs: Long,
)

class ReconstructionResult(val model: ScannedModel, val report: ReconstructionReport)

class ReconstructionException(message: String, cause: Throwable? = null) : Exception(message, cause)

fun interface Reconstructor {
    /**
     * Blocking. Call from a worker thread. Progress fractions range from 0 to 1.
     * @throws ReconstructionException when no valid, non-empty model can be produced.
     */
    fun reconstruct(
        keyframes: List<Keyframe>,
        volume: ScanVolume,
        onProgress: (stage: String, fraction: Float) -> Unit,
    ): ReconstructionResult
}
