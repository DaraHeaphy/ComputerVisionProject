package com.scantoar.capture

import android.graphics.ImageFormat
import android.media.Image
import kotlin.math.roundToInt

internal class PackedCameraPixels(
    val luminanceBytes: ByteArray,
    val rgb888Bytes: ByteArray,
)

internal object Yuv420CameraImageConverter {
    fun copyToPackedLuminanceAndRgb(cameraImage: Image): PackedCameraPixels {
        require(cameraImage.format == ImageFormat.YUV_420_888)
        val imageWidthPixels = cameraImage.width
        val imageHeightPixels = cameraImage.height
        val (luminancePlane, blueChromaPlane, redChromaPlane) = cameraImage.planes
        val luminanceBytes = ByteArray(imageWidthPixels * imageHeightPixels)
        val rgb888Bytes = ByteArray(luminanceBytes.size * RGB_CHANNELS_PER_PIXEL)

        copyPackedLuminanceRows(luminancePlane, imageWidthPixels, imageHeightPixels, luminanceBytes)
        writePackedRgb888(
            imageWidthPixels,
            imageHeightPixels,
            luminanceBytes,
            blueChromaPlane,
            redChromaPlane,
            rgb888Bytes,
        )
        return PackedCameraPixels(luminanceBytes, rgb888Bytes)
    }

    private fun copyPackedLuminanceRows(
        luminancePlane: Image.Plane,
        imageWidthPixels: Int,
        imageHeightPixels: Int,
        packedLuminanceBytes: ByteArray,
    ) {
        val luminanceBuffer = luminancePlane.buffer.duplicate()
        val firstLuminanceByteIndex = luminanceBuffer.position()
        val luminanceRowStrideBytes = luminancePlane.rowStride
        for (imageRow in 0 until imageHeightPixels) {
            luminanceBuffer.position(firstLuminanceByteIndex + imageRow * luminanceRowStrideBytes)
            luminanceBuffer.get(packedLuminanceBytes, imageRow * imageWidthPixels, imageWidthPixels)
        }
    }

    private fun writePackedRgb888(
        imageWidthPixels: Int,
        imageHeightPixels: Int,
        packedLuminanceBytes: ByteArray,
        blueChromaPlane: Image.Plane,
        redChromaPlane: Image.Plane,
        packedRgb888Bytes: ByteArray,
    ) {
        val blueChromaBuffer = blueChromaPlane.buffer
        val redChromaBuffer = redChromaPlane.buffer
        val firstBlueChromaByteIndex = blueChromaBuffer.position()
        val firstRedChromaByteIndex = redChromaBuffer.position()
        val blueChromaRowStrideBytes = blueChromaPlane.rowStride
        val redChromaRowStrideBytes = redChromaPlane.rowStride
        val blueChromaPixelStrideBytes = blueChromaPlane.pixelStride
        val redChromaPixelStrideBytes = redChromaPlane.pixelStride

        for (imageRow in 0 until imageHeightPixels) {
            val chromaRow = imageRow / LUMA_PIXELS_PER_CHROMA_SAMPLE_AXIS
            val blueChromaRowStart = firstBlueChromaByteIndex + chromaRow * blueChromaRowStrideBytes
            val redChromaRowStart = firstRedChromaByteIndex + chromaRow * redChromaRowStrideBytes
            val luminanceRowStart = imageRow * imageWidthPixels

            for (imageColumn in 0 until imageWidthPixels) {
                val chromaColumn = imageColumn / LUMA_PIXELS_PER_CHROMA_SAMPLE_AXIS
                val blueChromaIndex = blueChromaRowStart + chromaColumn * blueChromaPixelStrideBytes
                val redChromaIndex = redChromaRowStart + chromaColumn * redChromaPixelStrideBytes
                val blueChromaSample = blueChromaBuffer.get(blueChromaIndex).toInt() and MAX_CHANNEL_VALUE
                val redChromaSample = redChromaBuffer.get(redChromaIndex).toInt() and MAX_CHANNEL_VALUE
                val blueChromaOffset = blueChromaSample - NEUTRAL_CHROMA
                val redChromaOffset = redChromaSample - NEUTRAL_CHROMA
                val luminanceIndex = luminanceRowStart + imageColumn
                val luminance = packedLuminanceBytes[luminanceIndex].toInt() and MAX_CHANNEL_VALUE
                // Camera2's default JFIF transform uses full-range BT.601 coefficients.
                val red = luminance + 1.402 * redChromaOffset
                val green = luminance - 0.344136 * blueChromaOffset - 0.714136 * redChromaOffset
                val blue = luminance + 1.772 * blueChromaOffset

                val firstChannelIndex = luminanceIndex * RGB_CHANNELS_PER_PIXEL
                packedRgb888Bytes[firstChannelIndex] = toRgbChannelByte(red)
                packedRgb888Bytes[firstChannelIndex + 1] = toRgbChannelByte(green)
                packedRgb888Bytes[firstChannelIndex + 2] = toRgbChannelByte(blue)
            }
        }
    }

    private fun toRgbChannelByte(channelValue: Double): Byte =
        channelValue.roundToInt().coerceIn(0, MAX_CHANNEL_VALUE).toByte()

    private const val RGB_CHANNELS_PER_PIXEL = 3
    private const val LUMA_PIXELS_PER_CHROMA_SAMPLE_AXIS = 2
    private const val MAX_CHANNEL_VALUE = 255
    private const val NEUTRAL_CHROMA = 128
}
