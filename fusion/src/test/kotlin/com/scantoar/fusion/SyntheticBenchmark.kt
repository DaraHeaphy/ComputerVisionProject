package com.scantoar.fusion

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.fixtures.SyntheticConfig
import com.scantoar.fixtures.SyntheticScene
import com.scantoar.sfm.backend.SfmConfig
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.ReconstructionException

/**
 * Reproducible benchmark on synthetic scans with fixed seeds. Prints a Markdown table for the report.
 * Run with `./gradlew :fusion:benchmark`.
 */
private class Scenario(
    val name: String,
    val scene: SyntheticConfig,
    val depth: DepthFusionConfig? = null,
    val sfm: SfmConfig = SfmConfig(),
)

private val base = SyntheticConfig(pixelNoise = 0.5, outlierFraction = 0.02, arPoseNoiseMetres = 0.003)

private val scenarios = listOf(
    Scenario("Noise-free", SyntheticConfig()),
    Scenario("0.5 px noise, 2% outliers", base),
    Scenario("1.0 px noise", base.copy(pixelNoise = 1.0)),
    Scenario("2.0 px noise", base.copy(pixelNoise = 2.0)),
    Scenario("ARCore pose noise 1 cm", base.copy(arPoseNoiseMetres = 0.01)),
    Scenario("ARCore pose noise 3 cm", base.copy(arPoseNoiseMetres = 0.03)),
    Scenario("8 keyframes", base.copy(keyframes = 8)),
    Scenario("Low texture (15 pts/face)", base.copy(pointsPerFace = 15, groundPoints = 20)),
    Scenario("Forced known-pose fallback", base, sfm = SfmConfig(minRegisteredFraction = 1.1)),
    Scenario("Depth fusion, 1 cm voxels", base.copy(withDepth = true, depthNoiseMetres = 0.003), DepthFusionConfig()),
    Scenario("Depth fusion, 2 cm voxels", base.copy(withDepth = true, depthNoiseMetres = 0.003), DepthFusionConfig(voxelSizeMetres = 0.02)),
    Scenario("Rotation-only capture", base.copy(rotationOnly = true)),
)

fun main() {
    OpenCvTestSupport.load()
    println("| Scenario | Pose source | Registered | Sparse pts | Dense pts | Mean / median reproj. (px) | Pose RMSE (cm) | Dimension error W/H/D (%) | Time (ms) |")
    println("|---|---|---:|---:|---:|---:|---:|---:|---:|")
    for (s in scenarios) {
        val scene = SyntheticScene.build(s.scene)
        val reconstructor = SfmReconstructor(scene.frontEnd, s.sfm, s.depth)
        try {
            val d = reconstructor.reconstructDetailed(scene.keyframes, scene.volume)
            val r = d.result.report
            val box = scene.config.boxSize
            val dims = ModelMetrics.dimensions(d.result.model.vertices, minHeightMetres = 0.01, trimFraction = 0.01)
            val err = dims?.let { ModelMetrics.relativeErrors(it, Vec3(box, box, box)) }
            println(
                "| ${s.name} | ${r.poseSource} | ${r.registeredKeyframes}/${r.totalKeyframes} | ${r.sparsePoints} | " +
                    "${d.diagnostics.densePoints} | %.2f / %.2f | ${r.arAlignmentRmseMetres?.let { "%.2f".format(it * 100) } ?: "-"} | ".format(
                        r.meanReprojectionErrorPx, d.diagnostics.medianReprojectionErrorPx,
                    ) +
                    "${err?.let { "%.1f / %.1f / %.1f".format(it.x * 100, it.y * 100, it.z * 100) } ?: "-"} | ${r.processingMs} |",
            )
            d.diagnostics.fallbackReason?.let { println("|  -> fallback: $it | | | | | | | | |") }
        } catch (e: ReconstructionException) {
            println("| ${s.name} | failed | - | - | - | - | - | - | ${e.message} |")
        }
    }
}
