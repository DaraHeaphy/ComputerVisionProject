package com.scantoar.fusion

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.fixtures.SyntheticConfig
import com.scantoar.fixtures.SyntheticScene
import com.scantoar.sfm.backend.SfmBackend
import com.scantoar.sfm.backend.SfmConfig
import com.scantoar.shared.PoseSource
import kotlin.math.hypot
import kotlin.math.sqrt

// why dense captures fall back to arcore poses: reason, best median displacement and accuracy
private fun check(name: String, scene: SyntheticConfig, config: SfmConfig, seeds: Int) {
    val reasons = HashMap<String, Int>(); val error = ArrayList<Double>(); val ms = ArrayList<Double>(); val rmse = ArrayList<Double>()
    var sfm = 0; var bestDisplacement = 0.0
    for (seed in 1..seeds) {
        val s = SyntheticScene.build(scene.copy(seed = seed.toLong()))
        bestDisplacement = maxOf(bestDisplacement, s.pairs.maxOf { p ->
            p.trackIds.indices.map { hypot((p.pixelsA[2 * it] - p.pixelsB[2 * it]).toDouble(), (p.pixelsA[2 * it + 1] - p.pixelsB[2 * it + 1]).toDouble()) }.sorted().let { it[it.size / 2] }
        })
        val start = System.nanoTime()
        val r = SfmBackend(config).reconstruct(s.keyframes, s.pairs)
        ms += (System.nanoTime() - start) / 1e6
        if (r.poseSource == PoseSource.SFM) sfm++
        r.alignmentRmseMetres?.let { rmse += it * 100 }
        r.fallbackReason?.let { reasons.merge(it.replace(Regex("0\\.\\d+ m exceeds"), "x m exceeds"), 1, Int::plus) }
        error += r.points.map { p -> (p.position - s.worldPoints[p.trackId]).let { sqrt(it dot it) } * 1000 }.sorted().let { it[it.size / 2] }
    }
    fun mid(v: List<Double>) = v.sorted().getOrElse(v.size / 2) { Double.NaN }
    println("RESULT %-46s sfm %d/%d bestMedianDisp %.1f px rmse %.2f cm err %.2f mm (max %.2f) %.0f ms %s".format(name, sfm, seeds, bestDisplacement, mid(rmse), mid(error), error.max(), mid(ms), reasons))
}

fun main() {
    OpenCvTestSupport.load()
    val n = 5
    val base = SyntheticConfig(pixelNoise = 0.5, outlierFraction = 0.02, arPoseNoiseMetres = 0.003)
    check("warmup", base, SfmConfig(), 3)
    for (k in listOf(24, 30, 36, 48)) check("320px $k kf default", base.copy(keyframes = k), SfmConfig(), n)
    for (k in listOf(48, 72)) check("320px $k kf displacement>10", base.copy(keyframes = k), SfmConfig(minInitialDisplacementPx = 10.0), n)
    for (k in listOf(48, 72)) check("320px $k kf match next 8", base.copy(keyframes = k, neighbourPairs = 8), SfmConfig(), n)
    // closer to the phone: 640x480, full orbit, 5 cm between keyframes
    val phone = base.copy(width = 640, height = 480, focal = 500.0, arcDegrees = 350.0)
    for (k in listOf(24, 48, 69)) check("640px orbit $k kf default", phone.copy(keyframes = k), SfmConfig(), n)
    for (k in listOf(48, 69)) check("640px orbit $k kf displacement>10", phone.copy(keyframes = k), SfmConfig(minInitialDisplacementPx = 10.0), n)
    for (k in listOf(69)) check("640px orbit $k kf match next 8", phone.copy(keyframes = k, neighbourPairs = 8), SfmConfig(), n)
}
