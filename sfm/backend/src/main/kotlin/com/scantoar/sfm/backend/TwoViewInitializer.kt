package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.Mat3
import com.scantoar.sfm.backend.math.Rigid
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.Intrinsics
import com.scantoar.shared.VerifiedPair
import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import kotlin.math.hypot

// starts the reconstruction from the best keyframe pair (plan section 7, step 1)
class TwoViewInitializer(private val config: SfmConfig) {

    // candidate pairs with enough parallax, most inliers first
    fun rankPairs(pairs: List<VerifiedPair>): List<VerifiedPair> =
        pairs.filter { it.trackIds.size >= config.minInitialPoints && medianDisplacementPx(it) > config.minInitialDisplacementPx }
            .sortedByDescending { it.trackIds.size }

    // tries ranked pairs until one gives enough points; leaves the map empty on failure
    fun initialize(map: SparseMap, pairs: List<VerifiedPair>): Boolean {
        val indexById = map.keyframes.withIndex().associate { (i, kf) -> kf.id to i }
        for (pair in rankPairs(pairs).take(config.maxInitialPairAttempts)) {
            val a = indexById[pair.keyframeA] ?: continue
            val b = indexById[pair.keyframeB] ?: continue
            val relative = relativePose(map, a, b, pair) ?: continue
            map.clear()
            map.poses[a] = Rigid.IDENTITY
            map.poses[b] = relative
            for (track in map.tracks) {
                val oa = track.observationIn(a) ?: continue
                val ob = track.observationIn(b) ?: continue
                val views = listOf(View(a, map.camera(a), oa.pixel), View(b, map.camera(b), ob.pixel))
                val p = Triangulation.triangulate(views) ?: continue
                if (PointFilter.accepts(p, views, config)) map.points[track.id] = MapPoint(track.id, p, views)
            }
            if (map.points.size >= config.minInitialPoints) return true
            map.clear()
        }
        return false
    }

    // pose of camera b relative to camera a with unit baseline, from the essential matrix
    private fun relativePose(map: SparseMap, a: Int, b: Int, pair: VerifiedPair): Rigid? {
        val ka = map.keyframes[a].intrinsics
        val kb = map.keyframes[b].intrinsics
        val focal = (ka.meanFocal() + kb.meanFocal()) / 2

        val m1 = MatOfPoint2f(*normalisedPoints(pair.pixelsA, ka))
        val m2 = MatOfPoint2f(*normalisedPoints(pair.pixelsB, kb))
        val eye = Mat.eye(3, 3, CvType.CV_64F)
        val mask = Mat()
        val r = Mat()
        val t = Mat()
        var essential: Mat? = null
        try {
            essential = Calib3d.findEssentialMat(
                m1, m2, eye, Calib3d.RANSAC, config.essentialConfidence, config.essentialThresholdPx / focal,
                ESSENTIAL_MAX_ITERS, mask,
            )
            if (essential.empty() || essential.rows() < 3) return null
            // the solver can stack several solutions; ransac keeps the first
            val inliers = Calib3d.recoverPose(essential.rowRange(0, 3), m1, m2, eye, r, t, mask)
            if (inliers < config.minInitialPoints) return null
            val rv = DoubleArray(9).also { r.get(0, 0, it) }
            val tv = DoubleArray(3).also { t.get(0, 0, it) }
            return Rigid(Mat3(rv), Vec3(tv[0], tv[1], tv[2]))
        } finally {
            m1.release()
            m2.release()
            eye.release()
            mask.release()
            r.release()
            t.release()
            essential?.release()
        }
    }

    // converts packed (u, v) pixels to normalised opencv points
    private fun normalisedPoints(pixels: FloatArray, k: Intrinsics): Array<Point> =
        Array(pixels.size / 2) {
            val n = k.normalise(Pixel(pixels[2 * it].toDouble(), pixels[2 * it + 1].toDouble()))
            Point(n.u, n.v)
        }

    companion object {
        private const val ESSENTIAL_MAX_ITERS = 1000

        // median pixel distance between matched points of a pair
        fun medianDisplacementPx(pair: VerifiedPair): Double {
            val d = DoubleArray(pair.trackIds.size) {
                hypot(
                    (pair.pixelsA[2 * it] - pair.pixelsB[2 * it]).toDouble(),
                    (pair.pixelsA[2 * it + 1] - pair.pixelsB[2 * it + 1]).toDouble(),
                )
            }
            if (d.isEmpty()) return 0.0
            d.sort()
            return d[d.size / 2]
        }
    }
}
