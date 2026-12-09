package com.scantoar.sfm.frontend

import com.scantoar.shared.Keyframe
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

internal class GrayAndRgbPlanes(
    val imageWidth: Int,
    val imageHeight: Int,
    val grayPlaneBytes: ByteArray,
    val rgbPlaneBytes: ByteArray,
)

internal fun createIdentityPoseColumnMajor(): FloatArray = floatArrayOf(
    1f, 0f, 0f, 0f,
    0f, 1f, 0f, 0f,
    0f, 0f, 1f, 0f,
    0f, 0f, 0f, 1f,
)

internal fun convertGrayPlaneToOpenCvMat(keyframe: Keyframe): Mat {
    val imageWidth = keyframe.intrinsics.width
    val imageHeight = keyframe.intrinsics.height
    require(keyframe.gray.size == imageWidth * imageHeight) { "Keyframe ${keyframe.id}: gray plane has the wrong size" }
    val oneBytePerPixelImage = Mat(imageHeight, imageWidth, CvType.CV_8UC1)
    oneBytePerPixelImage.put(0, 0, keyframe.gray)
    return oneBytePerPixelImage
}

internal fun convertRgbPlaneToOpenCvMat(keyframe: Keyframe): Mat {
    val imageWidth = keyframe.intrinsics.width
    val imageHeight = keyframe.intrinsics.height
    require(keyframe.rgb.size == imageWidth * imageHeight * 3) { "Keyframe ${keyframe.id}: rgb plane has the wrong size" }
    val threeBytesPerPixelImage = Mat(imageHeight, imageWidth, CvType.CV_8UC3)
    threeBytesPerPixelImage.put(0, 0, keyframe.rgb)
    return threeBytesPerPixelImage
}

internal fun convertBgrMatToGrayAndRgbPlanes(imageInBgrOrder: Mat): GrayAndRgbPlanes = useMatsThenRelease {
    val imageWidth = imageInBgrOrder.cols()
    val imageHeight = imageInBgrOrder.rows()
    val imageInRgbOrder = releaseLater(Mat())
    Imgproc.cvtColor(imageInBgrOrder, imageInRgbOrder, Imgproc.COLOR_BGR2RGB)
    val grayImage = releaseLater(Mat())
    Imgproc.cvtColor(imageInBgrOrder, grayImage, Imgproc.COLOR_BGR2GRAY)

    val rgbPlaneBytes = ByteArray(imageWidth * imageHeight * 3)
    imageInRgbOrder.get(0, 0, rgbPlaneBytes)
    val grayPlaneBytes = ByteArray(imageWidth * imageHeight)
    grayImage.get(0, 0, grayPlaneBytes)
    GrayAndRgbPlanes(imageWidth, imageHeight, grayPlaneBytes, rgbPlaneBytes)
}
