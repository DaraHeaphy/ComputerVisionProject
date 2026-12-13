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

/** Where the final camera poses came from: SfM aligned to ARCore, or ARCore directly as a fallback. */
enum class PoseSource { SFM, ARCORE }

/** Summary statistics of a reconstruction, shown to the user after a scan. */
data class ReconstructionReport(
    val poseSource: PoseSource,
    val registeredKeyframes: Int,
    val totalKeyframes: Int,
    val sparsePoints: Int,
    val meanReprojectionErrorPx: Float,
    val arAlignmentRmseMetres: Float?, // Null when ARCore poses are used directly.
    val processingMs: Long,
)

/** The reconstructed model and its report. */
class ReconstructionResult(val model: ScannedModel, val report: ReconstructionReport)

/** Thrown when reconstruction cannot produce a valid, non-empty model. */
class ReconstructionException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Turns captured keyframes into a 3D model of what is inside the scan volume. */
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
