package com.scantoar.sfm.backend.math

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat

/** Singular value decomposition `A = U diag(w) Vt`, results row-major. */
class SvdResult(
    val u: DoubleArray, val uRows: Int, val uCols: Int,
    val w: DoubleArray,
    val vt: DoubleArray, val vtRows: Int, val vtCols: Int,
)

object Svd {
    /** Full SVD of a row-major [rows] x [cols] matrix, via OpenCV. */
    fun decompose(a: DoubleArray, rows: Int, cols: Int): SvdResult {
        require(a.size == rows * cols)
        val src = Mat(rows, cols, CvType.CV_64F)
        val w = Mat()
        val u = Mat()
        val vt = Mat()
        try {
            src.put(0, 0, *a)
            Core.SVDecomp(src, w, u, vt, Core.SVD_FULL_UV)
            return SvdResult(
                u.toDoubles(), u.rows(), u.cols(),
                w.toDoubles(),
                vt.toDoubles(), vt.rows(), vt.cols(),
            )
        } finally {
            src.release(); w.release(); u.release(); vt.release()
        }
    }

    private fun Mat.toDoubles(): DoubleArray {
        val out = DoubleArray(rows() * cols())
        get(0, 0, out)
        return out
    }
}
