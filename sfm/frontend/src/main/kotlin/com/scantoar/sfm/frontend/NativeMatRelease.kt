package com.scantoar.sfm.frontend

import org.opencv.core.Mat

/** Collects Mats to release together: OpenCV Mats live in native memory that the garbage collector never frees. */
internal class NativeMatsToRelease {
    private val matsToRelease = ArrayList<Mat>()

    fun <MatType : Mat> releaseLater(mat: MatType): MatType {
        matsToRelease += mat
        return mat
    }

    fun releaseAll() = matsToRelease.forEach { mat -> mat.release() }
}

/** Runs [useMats], then releases every Mat registered with releaseLater, even when [useMats] throws. */
internal inline fun <Result> useMatsThenRelease(useMats: NativeMatsToRelease.() -> Result): Result {
    val nativeMatsToRelease = NativeMatsToRelease()
    try {
        return nativeMatsToRelease.useMats()
    } finally {
        nativeMatsToRelease.releaseAll()
    }
}
