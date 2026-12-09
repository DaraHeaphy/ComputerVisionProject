package com.scantoar.fusion

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.fixtures.SyntheticConfig
import com.scantoar.fixtures.SyntheticScene
import com.scantoar.sfm.backend.SfmConfig
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.ReconstructionException

private class Scenario(
    val name: String,
    val scene: SyntheticConfig,
    val depth: DepthFusionConfig? = null,
    val sfm: SfmConfig = SfmConfig(),
)

private val baseline = SyntheticConfig(pixelNoise = 0.5, outlierFraction = 0.02, arPoseNoiseMetres = 0.003)

private val scenarios = listOf(
    Scenario("Noise-free", SyntheticConfig()),
    Scenario("0.5 px noise, 2% outliers", baseline),
    Scenario("1.0 px noise", baseline.copy(pixelNoise = 1.0)),
    Scenario("2.0 px noise", baseline.copy(pixelNoise = 2.0)),
    Scenario("ARCore pose noise 1 cm", baseline.copy(arPoseNoiseMetres = 0.01)),
    Scenario("ARCore pose noise 3 cm", baseline.copy(arPoseNoiseMetres = 0.03)),
    Scenario("8 keyframes", baseline.copy(keyframes = 8)),
    Scenario("Low texture (15 pts/face)", baseline.copy(pointsPerFace = 15, groundPoints = 20)),
    Scenario("Forced known-pose fallback", baseline, sfm = SfmConfig(minRegisteredFraction = 1.1)),
    Scenario("Depth fusion, 1 cm voxels", baseline.copy(withDepth = true, depthNoiseMetres = 0.003), DepthFusionConfig()),
    Scenario("Depth fusion, 2 cm voxels", baseline.copy(withDepth = true, depthNoiseMetres = 0.003), DepthFusionConfig(voxelSizeMetres = 0.02)),
    Scenario("Rotation-only capture", baseline.copy(rotationOnly = true)),
)

private fun formatted(value: Double, decimals: Int) = "%.${decimals}f".format(value)

// fixed seeds keep the table reproducible; run with ./gradlew :fusion:benchmark
fun main() {
    OpenCvTestSupport.load()
    println("| Scenario | Pose source | Registered | Sparse pts | Dense pts | Mean / median reproj. (px) | Pose RMSE (cm) | Dimension error W/H/D (%) | Time (ms) |")
    println("|---|---|---:|---:|---:|---:|---:|---:|---:|")
    for (scenario in scenarios) {
        val scene = SyntheticScene.build(scenario.scene)
        try {
            val detailed = SfmReconstructor(scene.frontEnd, scenario.sfm, scenario.depth).reconstructWithDiagnostics(scene.keyframes, scene.volume)
            val report = detailed.result.report
            val boxSize = scene.config.boxSize
            val dimensions = ModelMetrics.widthHeightDepth(detailed.result.model.vertices, minHeightMetres = 0.01, trimFraction = 0.01)
            val errors = dimensions?.let { ModelMetrics.relativeErrorPerAxis(it, Vec3(boxSize, boxSize, boxSize)) }

            val reprojection = "${formatted(report.meanReprojectionErrorPx.toDouble(), 2)} / ${formatted(detailed.diagnostics.medianReprojectionErrorPx, 2)}"
            val rmse = report.arAlignmentRmseMetres?.let { formatted(it * 100.0, 2) } ?: "-"
            val dimensionErrors = errors?.let { "${formatted(it.x * 100, 1)} / ${formatted(it.y * 100, 1)} / ${formatted(it.z * 100, 1)}" } ?: "-"
            val registered = "${report.registeredKeyframes}/${report.totalKeyframes}"
            println(
                "| ${scenario.name} | ${report.poseSource} | $registered | ${report.sparsePoints} | ${detailed.diagnostics.densePoints} " +
                    "| $reprojection | $rmse | $dimensionErrors | ${report.processingMs} |",
            )
            detailed.diagnostics.fallbackReason?.let { println("|  -> fallback: $it | | | | | | | | |") }
        } catch (failure: ReconstructionException) {
            println("| ${scenario.name} | failed | - | - | - | - | - | - | ${failure.message} |")
        }
    }
}
