package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.RigidTransform
import com.scantoar.shared.Intrinsics
import com.scantoar.shared.VerifiedPair
import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import kotlin.math.hypot

class TwoViewInitializer(private val config: SfmConfig) {

    // leaves the map empty when no candidate pair yields enough points
    fun initializeFromBestPair(map: SparseMap, pairs: List<VerifiedPair>): Boolean {
        val indexById = keyframeIndexById(map.keyframes)
        for (pair in pairsWithParallaxMostInliersFirst(pairs).take(config.maxInitialPairAttempts)) {
            val indexA = indexById[pair.keyframeA] ?: continue
            val indexB = indexById[pair.keyframeB] ?: continue
            if (tryInitializeFrom(map, pair, indexA, indexB)) return true
        }
        return false
    }

    private fun pairsWithParallaxMostInliersFirst(pairs: List<VerifiedPair>): List<VerifiedPair> =
        pairs.filter { it.trackIds.size >= config.minInitialPoints && medianDisplacementPx(it) > config.minInitialDisplacementPx }
            .sortedByDescending { it.trackIds.size }

    private fun tryInitializeFrom(map: SparseMap, pair: VerifiedPair, indexA: Int, indexB: Int): Boolean {
        val bFromA = relativePoseFromEssentialMatrix(map, pair, indexA, indexB) ?: return false
        map.reset()
        // the first camera defines the sfm frame and the baseline defines its unit length
        map.cameraFromWorldByKeyframe[indexA] = RigidTransform.IDENTITY
        map.cameraFromWorldByKeyframe[indexB] = bFromA
        triangulateTracksSeenByBoth(map, indexA, indexB)
        if (map.pointsByTrackId.size >= config.minInitialPoints) return true
        map.reset()
        return false
    }

    private fun triangulateTracksSeenByBoth(map: SparseMap, indexA: Int, indexB: Int) {
        for (track in map.tracks) {
            val seenInA = track.observationIn(indexA) ?: continue
            val seenInB = track.observationIn(indexB) ?: continue
            val views = listOf(
                View(indexA, map.cameraFor(indexA), seenInA.pixel),
                View(indexB, map.cameraFor(indexB), seenInB.pixel),
            )
            val position = Triangulation.triangulateLinear(views) ?: continue
            if (PointChecks.isAcceptable(position, views, config)) {
                map.pointsByTrackId[track.id] = TriangulatedPoint(track.id, position, views)
            }
        }
    }

    private fun relativePoseFromEssentialMatrix(map: SparseMap, pair: VerifiedPair, indexA: Int, indexB: Int): RigidTransform? {
        val intrinsicsA = map.keyframes[indexA].intrinsics
        val intrinsicsB = map.keyframes[indexB].intrinsics
        // working in normalised coordinates lets the two keyframes have different intrinsics
        val pointsA = MatOfPoint2f(*normalisedPoints(pair.pixelsA, intrinsicsA))
        val pointsB = MatOfPoint2f(*normalisedPoints(pair.pixelsB, intrinsicsB))
        val identityCamera = Mat.eye(3, 3, CvType.CV_64F)
        val inlierMask = Mat()
        val rotation = Mat()
        val translation = Mat()
        var essential: Mat? = null
        try {
            val thresholdInNormalisedUnits =
                config.essentialThresholdPx / ((intrinsicsA.meanFocalLength() + intrinsicsB.meanFocalLength()) / 2)
            essential = Calib3d.findEssentialMat(
                pointsA, pointsB, identityCamera, Calib3d.RANSAC, config.essentialConfidence,
                thresholdInNormalisedUnits, ESSENTIAL_MAX_ITERATIONS, inlierMask,
            )
            if (essential.empty() || essential.rows() < 3) return null
            // the five-point solver can stack several 3x3 solutions; ransac ranks the first best
            val inliers = Calib3d.recoverPose(
                essential.rowRange(0, 3), pointsA, pointsB, identityCamera, rotation, translation, inlierMask,
            )
            if (inliers < config.minInitialPoints) return null
            return OpenCvPose.rigidTransformFromRotationMatrix(rotation, translation)
        } finally {
            pointsA.release()
            pointsB.release()
            identityCamera.release()
            inlierMask.release()
            rotation.release()
            translation.release()
            essential?.release()
        }
    }

    private fun normalisedPoints(packedUv: FloatArray, intrinsics: Intrinsics): Array<Point> =
        Array(packedUv.size / 2) {
            val n = intrinsics.toNormalisedCoordinates(Pixel(packedUv[2 * it].toDouble(), packedUv[2 * it + 1].toDouble()))
            Point(n.u, n.v)
        }

    private fun medianDisplacementPx(pair: VerifiedPair): Double {
        val displacements = pair.trackIds.indices.map {
            hypot(
                (pair.pixelsA[2 * it] - pair.pixelsB[2 * it]).toDouble(),
                (pair.pixelsA[2 * it + 1] - pair.pixelsB[2 * it + 1]).toDouble(),
            )
        }.sorted()
        return if (displacements.isEmpty()) 0.0 else displacements[displacements.size / 2]
    }

    private companion object {
        const val ESSENTIAL_MAX_ITERATIONS = 1000
    }
}
