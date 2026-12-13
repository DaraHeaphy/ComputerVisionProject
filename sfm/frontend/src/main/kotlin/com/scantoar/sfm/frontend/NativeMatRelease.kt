package com.scantoar.sfm.frontend

import org.opencv.core.Mat

/** Collects Mats to release together: OpenCV Mats live in native memory that the garbage collector never frees. */
internal class NativeMatsToRelease {
    private val matsToRelease = ArrayList<Mat>()

    /** Registers [mat] to be released by [releaseAll] and returns it, so it can wrap a Mat where it is created. */
    fun <MatType : Mat> releaseLater(mat: MatType): MatType {
        matsToRelease += mat
        return mat
    }

    /** Releases every registered Mat. */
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

/** Hands [mat] to [useMat]; if [useMat] throws, the Mat is released first, otherwise the caller owns it. */
internal inline fun <MatType : Mat, Result> releaseMatIfThrows(mat: MatType, useMat: (MatType) -> Result): Result {
    try {
        return useMat(mat)
    } catch (failure: Throwable) {
        mat.release()
        throw failure
    }
}
