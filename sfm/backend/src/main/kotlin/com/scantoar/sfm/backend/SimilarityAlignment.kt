package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.Mat3
import com.scantoar.sfm.backend.math.RigidTransform
import com.scantoar.sfm.backend.math.Svd
import com.scantoar.sfm.backend.math.Vec3
import kotlin.math.sqrt

/** A 7-degree-of-freedom similarity transform: target = scale * rotation * source + translation. */
class Similarity(val scale: Double, val rotation: Mat3, val translation: Vec3) {
    /** Maps [point] from the source frame into the target frame. */
    fun transform(point: Vec3): Vec3 = rotation * point * scale + translation

    /**
     * Re-expresses a camera-from-source pose as a camera-from-target pose.
     * The camera's translation is scaled with the scene, so the camera keeps seeing the same pixels.
     */
    fun transformCameraPose(cameraFromSource: RigidTransform): RigidTransform {
        val newRotation = cameraFromSource.rotation * rotation.transpose()
        return RigidTransform(newRotation, cameraFromSource.translation * scale - newRotation * translation)
    }
}

/** Umeyama's (1991) closed-form least-squares fit of a similarity transform between two point sets. */
object Umeyama {

    /**
     * Finds the similarity that best maps [source] onto [target] (matched by index) in the least-squares sense.
     *
     * The rotation comes from the SVD of the cross-covariance matrix, with a sign fix so it is never a reflection.
     *
     * @return the fit, or null for fewer than three points or collinear points, which leave the rotation about their line undetermined.
     */
    fun fitSimilarity(source: List<Vec3>, target: List<Vec3>): Similarity? {
        require(source.size == target.size)
        if (source.size < 3) return null
        val sourceCentroid = centroid(source)
        val targetCentroid = centroid(target)
        val sourceVariance = meanSquaredDistance(source, sourceCentroid)
        if (sourceVariance < 1e-18) return null

        val svd = Svd.decompose(crossCovariance(source, sourceCentroid, target, targetCentroid), 3, 3)
        val (s0, s1, s2) = svd.singularValues.toList()
        // collinear points leave the rotation about their line undetermined
        if (s1 < 1e-9 * maxOf(s0, 1e-30)) return null

        val u = Mat3(svd.u)
        val vTransposed = Mat3(svd.vTransposed)
        val reflectionSign = if (u.determinant() * vTransposed.determinant() < 0) -1.0 else 1.0
        val rotation = u * Mat3.diagonal(1.0, 1.0, reflectionSign) * vTransposed
        val scale = (s0 + s1 + reflectionSign * s2) / sourceVariance
        return Similarity(scale, rotation, targetCentroid - rotation * sourceCentroid * scale)
    }

    /** The root-mean-square distance between each transformed source point and its target, in target units. */
    fun rootMeanSquareError(similarity: Similarity, source: List<Vec3>, target: List<Vec3>): Double =
        sqrt(source.indices.sumOf { (similarity.transform(source[it]) - target[it]).let { e -> e dot e } } / source.size)

    /** The mean of [points]. */
    private fun centroid(points: List<Vec3>) = points.reduce(Vec3::plus) * (1.0 / points.size)

    /** The mean squared distance of [points] from [centre]: the variance used to recover scale. */
    private fun meanSquaredDistance(points: List<Vec3>, centre: Vec3) =
        points.sumOf { (it - centre).let { d -> d dot d } } / points.size

    /** The 3x3 cross-covariance of the centred target and source points, row-major. */
    private fun crossCovariance(source: List<Vec3>, sourceCentroid: Vec3, target: List<Vec3>, targetCentroid: Vec3): DoubleArray {
        val covariance = DoubleArray(9)
        for (i in source.indices) {
            val s = (source[i] - sourceCentroid).let { doubleArrayOf(it.x, it.y, it.z) }
            val t = (target[i] - targetCentroid).let { doubleArrayOf(it.x, it.y, it.z) }
            for (row in 0 until 3) {
                for (col in 0 until 3) covariance[row * 3 + col] += t[row] * s[col] / source.size
            }
        }
        return covariance
    }
}
