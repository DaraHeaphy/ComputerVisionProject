package com.scantoar.sfm.backend.math

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat

/** The full singular value decomposition A = U * diag(singularValues) * Vt, with matrices stored row-major. */
class SvdResult(
    val u: DoubleArray,
    val singularValues: DoubleArray,
    val vTransposed: DoubleArray,
    private val vTransposedRows: Int,
    private val vTransposedCols: Int,
) {
    /** The last row of Vt: the least-squares solution of the homogeneous system A * x = 0 with |x| = 1. */
    fun rightVectorOfSmallestSingularValue(): DoubleArray {
        val start = (vTransposedRows - 1) * vTransposedCols
        return vTransposed.copyOfRange(start, start + vTransposedCols)
    }
}

/** Singular value decomposition backed by OpenCV. */
object Svd {
    /** Computes the full SVD of the [rows] x [cols] matrix given in [rowMajor] order. */
    fun decompose(rowMajor: DoubleArray, rows: Int, cols: Int): SvdResult {
        require(rowMajor.size == rows * cols)
        val source = Mat(rows, cols, CvType.CV_64F)
        val w = Mat()
        val u = Mat()
        val vt = Mat()
        try {
            source.put(0, 0, *rowMajor)
            Core.SVDecomp(source, w, u, vt, Core.SVD_FULL_UV)
            return SvdResult(u.toDoubleArray(), w.toDoubleArray(), vt.toDoubleArray(), vt.rows(), vt.cols())
        } finally {
            source.release()
            w.release()
            u.release()
            vt.release()
        }
    }
}

/** Copies a CV_64F Mat's entries into a row-major array. */
fun Mat.toDoubleArray(): DoubleArray = DoubleArray(rows() * cols()).also { get(0, 0, it) }
