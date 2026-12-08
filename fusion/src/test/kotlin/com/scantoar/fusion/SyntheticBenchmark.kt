package com.scantoar.fusion

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.fixtures.SyntheticConfig
import com.scantoar.fixtures.SyntheticScene
import com.scantoar.sfm.backend.SfmConfig
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.ReconstructionException

// one benchmark case: scene settings plus optional depth and sfm settings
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

// formats a number with the given decimals
private fun f(value: Double, decimals: Int) = "%.${decimals}f".format(value)

// runs every scenario with fixed seeds and prints a markdown table (./gradlew :fusion:benchmark)
fun main() {
    OpenCvTestSupport.load()
    println("| Scenario | Pose source | Registered | Sparse pts | Dense pts | Mean / median reproj. (px) | Pose RMSE (cm) | Dimension error W/H/D (%) | Time (ms) |")
    println("|---|---|---:|---:|---:|---:|---:|---:|---:|")
    for (s in scenarios) {
        val scene = SyntheticScene.build(s.scene)
        try {
            val d = SfmReconstructor(scene.frontEnd, s.sfm, s.depth).reconstructDetailed(scene.keyframes, scene.volume)
            val r = d.result.report
            val box = scene.config.boxSize
            val dims = ModelMetrics.dimensions(d.result.model.vertices, minHeightMetres = 0.01, trimFraction = 0.01)
            val err = dims?.let { ModelMetrics.relativeErrors(it, Vec3(box, box, box)) }

            val reproj = "${f(r.meanReprojectionErrorPx.toDouble(), 2)} / ${f(d.diagnostics.medianReprojectionErrorPx, 2)}"
            val rmse = r.arAlignmentRmseMetres?.let { f(it * 100.0, 2) } ?: "-"
            val dimErr = err?.let { "${f(it.x * 100, 1)} / ${f(it.y * 100, 1)} / ${f(it.z * 100, 1)}" } ?: "-"
            val registered = "${r.registeredKeyframes}/${r.totalKeyframes}"
            println(
                "| ${s.name} | ${r.poseSource} | $registered | ${r.sparsePoints} | ${d.diagnostics.densePoints} " +
                    "| $reproj | $rmse | $dimErr | ${r.processingMs} |",
            )
            d.diagnostics.fallbackReason?.let { println("|  -> fallback: $it | | | | | | | | |") }
        } catch (e: ReconstructionException) {
            println("| ${s.name} | failed | - | - | - | - | - | - | ${e.message} |")
        }
    }
}
