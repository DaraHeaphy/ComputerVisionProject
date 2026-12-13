package com.scantoar.fusion

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.fixtures.SyntheticConfig
import com.scantoar.fixtures.SyntheticScene
import com.scantoar.sfm.backend.SfmBackend
import com.scantoar.sfm.backend.SfmConfig
import com.scantoar.shared.PoseSource
import com.scantoar.shared.ReconstructionException
import kotlin.math.sqrt

// multi-seed ablations for the report: median 3d point error against the known synthetic points
private fun median(values: List<Double>) = values.sorted().let { if (it.isEmpty()) Double.NaN else it[it.size / 2] }

private fun run(name: String, scene: SyntheticConfig, config: SfmConfig, seeds: Int = 20) {
    val errorsMm = ArrayList<Double>(); val rmseCm = ArrayList<Double>(); val points = ArrayList<Double>(); val ms = ArrayList<Double>()
    val reprojection = ArrayList<Double>()
    var sfm = 0; var failed = 0
    for (seed in 1..seeds) {
        val s = SyntheticScene.build(scene.copy(seed = seed.toLong()))
        val start = System.nanoTime()
        try {
            val r = SfmBackend(config).reconstruct(s.keyframes, s.pairs)
            ms += (System.nanoTime() - start) / 1e6
            if (r.poseSource == PoseSource.SFM) sfm++
            r.alignmentRmseMetres?.let { rmseCm += it * 100 }
            points += r.points.size.toDouble()
            reprojection += r.meanReprojectionErrorPx
            errorsMm += median(r.points.map { p -> (p.position - s.worldPoints[p.trackId]).let { sqrt(it dot it) } * 1000 })
        } catch (e: ReconstructionException) { failed++ }
    }
    println("RESULT %-42s sfm %2d/%d failed %d pts %.0f reproj %.2f rmse %.2f cm | pointErr median %.2f mm (min %.2f max %.2f) | %.0f ms".format(
        name, sfm, seeds, failed, median(points), median(reprojection), median(rmseCm), median(errorsMm),
        errorsMm.minOrNull() ?: Double.NaN, errorsMm.maxOrNull() ?: Double.NaN, median(ms)))
}

fun main() {
    OpenCvTestSupport.load()
    val base = SyntheticConfig(pixelNoise = 0.5, outlierFraction = 0.02, arPoseNoiseMetres = 0.003)
    run("warmup", base, SfmConfig(), 5)
    println("--- pixel noise, default config")
    for (n in listOf(0.25, 0.5, 1.0, 1.5, 2.0)) run("noise $n", base.copy(pixelNoise = n), SfmConfig())
    println("--- refinement ablation (gate widened so that every run keeps sfm poses)")
    val open = SfmConfig(maxAlignmentRmseMetres = 10.0)
    for (n in listOf(0.5, 1.0)) for (rounds in listOf(0, 1, 3, 10)) run("noise $n rounds $rounds", base.copy(pixelNoise = n), open.copy(refinementRounds = rounds))
    println("--- sfm poses vs arcore poses")
    for (a in listOf(0.003, 0.01, 0.02, 0.03)) {
        run("ar noise $a sfm", base.copy(arPoseNoiseMetres = a), open)
        run("ar noise $a arcore poses", base.copy(arPoseNoiseMetres = a), SfmConfig(minRegisteredFraction = 1.1))
        run("ar noise $a default gate", base.copy(arPoseNoiseMetres = a), SfmConfig())
    }
    println("--- keyframes")
    for (k in listOf(3, 4, 6, 8, 12, 24, 48)) run("keyframes $k", base.copy(keyframes = k), SfmConfig(), 10)
    println("--- outliers")
    for (o in listOf(0.0, 0.05, 0.1, 0.2)) run("outliers $o", base.copy(outlierFraction = o), SfmConfig())
    println("--- fallback cost, one seed")
    for (k in listOf(24, 48, 72)) run("fallback keyframes $k", base.copy(keyframes = k), SfmConfig(minRegisteredFraction = 1.1), 1)
    for (k in listOf(24, 48, 72, 96)) run("sfm only keyframes $k", base.copy(keyframes = k), open, 1)
}
