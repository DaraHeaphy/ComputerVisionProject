package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.Mat3
import com.scantoar.sfm.backend.math.Rigid
import com.scantoar.sfm.backend.math.Svd
import com.scantoar.sfm.backend.math.Vec3
import kotlin.math.sqrt

// similarity transform p' = scale * r * p + t
class Similarity(val scale: Double, val r: Mat3, val t: Vec3) {
    // transforms a point
    fun apply(p: Vec3): Vec3 = r * p * scale + t

    // re-expresses a cameraFromWorld pose in the target frame
    fun transformPose(cameraFromSource: Rigid): Rigid {
        val rNew = cameraFromSource.r * r.transpose()
        return Rigid(rNew, cameraFromSource.t * scale - rNew * t)
    }
}

// umeyama similarity fitting between two point sets
object Umeyama {
    // least-squares similarity from src to dst, null for degenerate input
    fun fit(src: List<Vec3>, dst: List<Vec3>): Similarity? {
        require(src.size == dst.size)
        val n = src.size
        if (n < 3) return null
        val muS = src.reduce(Vec3::plus) * (1.0 / n)
        val muD = dst.reduce(Vec3::plus) * (1.0 / n)

        // cross-covariance of the centred point sets
        val sigma = DoubleArray(9)
        var varS = 0.0
        for (i in 0 until n) {
            val s = src[i] - muS
            val d = dst[i] - muD
            varS += s dot s
            val sv = doubleArrayOf(s.x, s.y, s.z)
            val dv = doubleArrayOf(d.x, d.y, d.z)
            for (r in 0 until 3) {
                for (c in 0 until 3) sigma[r * 3 + c] += dv[r] * sv[c]
            }
        }
        varS /= n
        for (k in 0 until 9) sigma[k] /= n
        if (varS < 1e-18) return null

        val svd = Svd.decompose(sigma, 3, 3)
        // collinear points leave the rotation about their line undetermined
        if (svd.w[1] < 1e-9 * maxOf(svd.w[0], 1e-30)) return null
        val u = Mat3(svd.u)
        val vt = Mat3(svd.vt)
        // flip the last axis if needed so the result is a rotation, not a reflection
        val sign = if (u.determinant() * vt.determinant() < 0) -1.0 else 1.0
        val flip = Mat3(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, sign))
        val r = u * flip * vt
        val scale = (svd.w[0] + svd.w[1] + sign * svd.w[2]) / varS
        val t = muD - r * muS * scale
        return Similarity(scale, r, t)
    }

    // root-mean-square distance between transformed src and dst
    fun rmse(sim: Similarity, src: List<Vec3>, dst: List<Vec3>): Double =
        sqrt(src.indices.sumOf { val e = sim.apply(src[it]) - dst[it]; e dot e } / src.size)
}
