package com.scantoar.sfm.frontend

import kotlin.math.hypot

// orb against sift on the rendered poster: speed, inliers and position error against the true homography
fun main() {
    nu.pattern.OpenCV.loadLocally()
    val scene = TexturedPosterScene()
    for (stepScale in listOf(1.0, 2.0, 3.0)) {
        fun homography(i: Int) = scene.posterPixelToImagePixelHomography(0.08 * stepScale * i, -0.03 * stepScale * i)
        val shots = (0 until 6).map { scene.renderKeyframe(homography(it), it) }
        for (type in FeatureDetectorType.entries) for (budget in listOf(2000, 10000)) {
            val frontEnd = OpenCvFrontEnd(FrontEndParameters(featureDetector = type, maximumKeypointsPerImage = budget))
            repeat(2) { frontEnd.match(shots) }
            val start = System.nanoTime()
            val result = frontEnd.matchKeyframesWithStatistics(shots)
            val ms = (System.nanoTime() - start) / 1e6
            val errors = result.verifiedPairs.flatMap { p ->
                val h = TexturedPosterScene.multiply3x3(homography(p.keyframeB), TexturedPosterScene.invert3x3(homography(p.keyframeA)))
                p.trackIds.indices.map { k ->
                    val t = TexturedPosterScene.applyHomographyToPixel(h, p.pixelsA[2 * k].toDouble(), p.pixelsA[2 * k + 1].toDouble())
                    hypot(t.x - p.pixelsB[2 * k], t.y - p.pixelsB[2 * k + 1])
                }
            }.sorted()
            val stats = result.statisticsPerKeyframePair
            println("step x$stepScale $type budget $budget: pairs ${result.verifiedPairs.size}/${stats.size} kp ${stats.map { it.keypointCountInA }.average().toInt()} ratio ${stats.sumOf { it.matchesPassingRatioTest }} inliers ${stats.sumOf { it.matchesConsistentWithCameraMotion }} kept ${stats.sumOf { it.matchesInConsistentTracks }} medianErr %.2f p95 %.2f ms %.0f".format(
                errors.getOrElse(errors.size / 2) { Double.NaN }, errors.getOrElse(errors.size * 95 / 100) { Double.NaN }, ms))
        }
    }
}
