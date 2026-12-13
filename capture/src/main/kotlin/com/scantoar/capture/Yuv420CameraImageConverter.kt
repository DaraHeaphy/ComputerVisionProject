package com.scantoar.capture

import android.graphics.ImageFormat
import android.media.Image
import kotlin.math.roundToInt

/** A camera image as packed row-major luminance (1 byte per pixel) and RGB888 (3 bytes per pixel). */
internal class PackedCameraPixels(
    val luminanceBytes: ByteArray,
    val rgb888Bytes: ByteArray,
)

/** Converts Android YUV_420_888 camera images, with arbitrary row and pixel strides, into packed planes. */
internal object Yuv420CameraImageConverter {
    /** Copies the Y plane as the gray image and converts Y, Cb, Cr to RGB. Throws if the image is not YUV_420_888. */
    fun copyToPackedLuminanceAndRgb(cameraImage: Image): PackedCameraPixels {
        require(cameraImage.format == ImageFormat.YUV_420_888) {
            "Expected YUV_420_888 camera image format, got ${cameraImage.format}."
        }
        val imageWidthPixels = cameraImage.width
        val imageHeightPixels = cameraImage.height
        val (luminancePlane, blueChromaPlane, redChromaPlane) = cameraImage.planes
        val packedLuminanceBytes = ByteArray(imageWidthPixels * imageHeightPixels)
        val packedRgb888Bytes = ByteArray(packedLuminanceBytes.size * RGB_CHANNELS_PER_PIXEL)

        copyLuminancePlaneToPackedRows(luminancePlane, imageWidthPixels, imageHeightPixels, packedLuminanceBytes)
        writePackedRgb888FromLuminanceAndChroma(
            imageWidthPixels,
            imageHeightPixels,
            packedLuminanceBytes,
            blueChromaPlane,
            redChromaPlane,
            packedRgb888Bytes,
        )
        return PackedCameraPixels(packedLuminanceBytes, packedRgb888Bytes)
    }

    /** Copies the Y plane row by row, dropping any row padding. */
    private fun copyLuminancePlaneToPackedRows(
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

    /** Converts every pixel to RGB, sharing each Cb and Cr sample across a 2x2 block of luminance pixels (4:2:0 subsampling). */
    private fun writePackedRgb888FromLuminanceAndChroma(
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
            val blueChromaRowStartByteIndex = firstBlueChromaByteIndex + chromaRow * blueChromaRowStrideBytes
            val redChromaRowStartByteIndex = firstRedChromaByteIndex + chromaRow * redChromaRowStrideBytes
            val packedLuminanceRowStartByteIndex = imageRow * imageWidthPixels

            for (imageColumn in 0 until imageWidthPixels) {
                val chromaColumn = imageColumn / LUMA_PIXELS_PER_CHROMA_SAMPLE_AXIS
                val blueChromaByteIndex = blueChromaRowStartByteIndex + chromaColumn * blueChromaPixelStrideBytes
                val redChromaByteIndex = redChromaRowStartByteIndex + chromaColumn * redChromaPixelStrideBytes
                val cbSample = blueChromaBuffer.get(blueChromaByteIndex).toInt() and MAX_UNSIGNED_BYTE_VALUE
                val crSample = redChromaBuffer.get(redChromaByteIndex).toInt() and MAX_UNSIGNED_BYTE_VALUE
                val packedLuminanceByteIndex = packedLuminanceRowStartByteIndex + imageColumn
                val luminanceSample = packedLuminanceBytes[packedLuminanceByteIndex].toInt() and MAX_UNSIGNED_BYTE_VALUE

                writeRgb888PixelFromYuvSamples(
                    luminanceSample,
                    cbSample,
                    crSample,
                    packedRgb888Bytes,
                    firstRgbChannelByteIndex = packedLuminanceByteIndex * RGB_CHANNELS_PER_PIXEL,
                )
            }
        }
    }

    /** Converts one Y, Cb, Cr sample to RGB with full-range BT.601 coefficients, the transform Camera2 uses by default. */
    private fun writeRgb888PixelFromYuvSamples(
        luminanceSample: Int,
        cbSample: Int,
        crSample: Int,
        packedRgb888Bytes: ByteArray,
        firstRgbChannelByteIndex: Int,
    ) {
        val centeredCbSample = cbSample - NEUTRAL_CHROMA_SAMPLE_VALUE
        val centeredCrSample = crSample - NEUTRAL_CHROMA_SAMPLE_VALUE
        val redChannelValue = luminanceSample + RED_FROM_CR_COEFFICIENT * centeredCrSample
        val greenChannelValue = luminanceSample - GREEN_FROM_CB_COEFFICIENT * centeredCbSample -
            GREEN_FROM_CR_COEFFICIENT * centeredCrSample
        val blueChannelValue = luminanceSample + BLUE_FROM_CB_COEFFICIENT * centeredCbSample

        packedRgb888Bytes[firstRgbChannelByteIndex] = roundAndClampToRgbChannelByte(redChannelValue)
        packedRgb888Bytes[firstRgbChannelByteIndex + 1] = roundAndClampToRgbChannelByte(greenChannelValue)
        packedRgb888Bytes[firstRgbChannelByteIndex + 2] = roundAndClampToRgbChannelByte(blueChannelValue)
    }

    /** Rounds a channel value and clamps it to 0..255. */
    private fun roundAndClampToRgbChannelByte(channelValue: Double): Byte =
        channelValue.roundToInt().coerceIn(0, MAX_UNSIGNED_BYTE_VALUE).toByte()

    private const val RGB_CHANNELS_PER_PIXEL = 3
    private const val LUMA_PIXELS_PER_CHROMA_SAMPLE_AXIS = 2
    private const val MAX_UNSIGNED_BYTE_VALUE = 255
    private const val NEUTRAL_CHROMA_SAMPLE_VALUE = 128

    // Camera2's default JFIF transform uses full-range BT.601 coefficients.
    private const val RED_FROM_CR_COEFFICIENT = 1.402
    private const val GREEN_FROM_CB_COEFFICIENT = 0.344136
    private const val GREEN_FROM_CR_COEFFICIENT = 0.714136
    private const val BLUE_FROM_CB_COEFFICIENT = 1.772
}
