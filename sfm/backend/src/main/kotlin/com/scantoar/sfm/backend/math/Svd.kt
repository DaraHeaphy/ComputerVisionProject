package com.scantoar.sfm.backend.math

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat

// singular value decomposition a = u * diag(w) * vt, all row-major
class SvdResult(
    val u: DoubleArray,
    val w: DoubleArray,
    val vt: DoubleArray,
    val vtRows: Int,
    val vtCols: Int,
)

// svd helper backed by opencv
object Svd {
    // full svd of a row-major matrix using opencv
    fun decompose(a: DoubleArray, rows: Int, cols: Int): SvdResult {
        require(a.size == rows * cols)
        val src = Mat(rows, cols, CvType.CV_64F)
        val w = Mat()
        val u = Mat()
        val vt = Mat()
        try {
            src.put(0, 0, *a)
            Core.SVDecomp(src, w, u, vt, Core.SVD_FULL_UV)
            return SvdResult(u.toDoubles(), w.toDoubles(), vt.toDoubles(), vt.rows(), vt.cols())
        } finally {
            src.release()
            w.release()
            u.release()
            vt.release()
        }
    }

    // copies a mat into a row-major double array
    private fun Mat.toDoubles(): DoubleArray {
        val out = DoubleArray(rows() * cols())
        get(0, 0, out)
        return out
    }
}
