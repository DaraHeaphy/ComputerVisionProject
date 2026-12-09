package com.scantoar.sfm.backend.math

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat

class SvdResult(
    val u: DoubleArray,
    val singularValues: DoubleArray,
    val vTransposed: DoubleArray,
    private val vTransposedRows: Int,
    private val vTransposedCols: Int,
) {
    // the least-squares solution of a homogeneous system a * x = 0
    fun rightVectorOfSmallestSingularValue(): DoubleArray {
        val start = (vTransposedRows - 1) * vTransposedCols
        return vTransposed.copyOfRange(start, start + vTransposedCols)
    }
}

object Svd {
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

fun Mat.toDoubleArray(): DoubleArray = DoubleArray(rows() * cols()).also { get(0, 0, it) }
