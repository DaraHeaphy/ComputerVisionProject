package com.scantoar.capture

import android.media.Image
import com.google.ar.core.CameraIntrinsics
import com.google.ar.core.Frame
import com.google.ar.core.exceptions.NotTrackingException
import com.google.ar.core.exceptions.NotYetAvailableException
import com.scantoar.shared.DepthFrame
import com.scantoar.shared.Intrinsics
import java.nio.ByteOrder

/** Copies ARCore's raw depth and confidence images into a [DepthFrame], skipping depth images that are not new. */
internal class ArCoreRawDepthCapture {
    private var lastCapturedDepthTimestampNanoseconds: Long? = null

    /**
     * Returns this frame's raw depth if ARCore has a new measurement, or null if depth is not yet available,
     * tracking is lost, or the depth image is a reprojection of one already captured.
     */
    fun tryCaptureDepthForKeyframe(arCoreFrame: Frame): DepthFrame? = try {
        arCoreFrame.acquireRawDepthImage16Bits().use readNewDepthImage@{ depthImage ->
            // ARCore can reproject a previous measurement into the current view without adding new depth evidence.
            if (depthImage.timestamp == lastCapturedDepthTimestampNanoseconds) return@readNewDepthImage null

            arCoreFrame.acquireRawDepthConfidenceImage().use { confidenceImage ->
                val depthFrame = packDepthAndConfidence(
                    depthImage,
                    confidenceImage,
                    arCoreFrame.camera.textureIntrinsics,
                )
                lastCapturedDepthTimestampNanoseconds = depthImage.timestamp
                depthFrame
            }
        }
    } catch (_: NotYetAvailableException) {
        null
    } catch (_: NotTrackingException) {
        null
    }

    /** Copies the strided depth (16-bit millimetres) and confidence planes into packed row-major arrays. */
    private fun packDepthAndConfidence(
        depthImage: Image,
        confidenceImage: Image,
        textureIntrinsics: CameraIntrinsics,
    ): DepthFrame {
        val depthWidth = depthImage.width
        val depthHeight = depthImage.height
        val depthPlane = depthImage.planes.single()
        val confidencePlane = confidenceImage.planes.single()
        val depthBytes = depthPlane.buffer.slice().order(ByteOrder.LITTLE_ENDIAN)
        val confidenceBytes = confidencePlane.buffer.slice()
        val packedDepthMillimetres = ShortArray(depthWidth * depthHeight)
        val packedConfidence = ByteArray(packedDepthMillimetres.size)

        for (row in 0 until depthHeight) {
            val depthRowOffset = row * depthPlane.rowStride
            val confidenceRowOffset = row * confidencePlane.rowStride
            for (column in 0 until depthWidth) {
                val packedPixelIndex = row * depthWidth + column
                packedDepthMillimetres[packedPixelIndex] =
                    depthBytes.getShort(depthRowOffset + column * depthPlane.pixelStride)
                packedConfidence[packedPixelIndex] =
                    confidenceBytes.get(confidenceRowOffset + column * confidencePlane.pixelStride)
            }
        }

        return DepthFrame(
            packedDepthMillimetres,
            packedConfidence,
            scaleTextureIntrinsicsToDepthResolution(textureIntrinsics, depthWidth, depthHeight),
        )
    }

    /** Scales the camera-texture intrinsics to the depth image's resolution, since raw depth uses the texture's field of view, which can differ from the CPU image's. */
    private fun scaleTextureIntrinsicsToDepthResolution(
        textureIntrinsics: CameraIntrinsics,
        depthWidth: Int,
        depthHeight: Int,
    ): Intrinsics {
        // ARCore's depth images use the camera texture's field of view, which can differ from the CPU image.
        val (textureWidth, textureHeight) = textureIntrinsics.imageDimensions
        val (textureFocalLengthX, textureFocalLengthY) = textureIntrinsics.focalLength
        val (texturePrincipalPointX, texturePrincipalPointY) = textureIntrinsics.principalPoint
        val scaleX = depthWidth.toFloat() / textureWidth
        val scaleY = depthHeight.toFloat() / textureHeight
        return Intrinsics(
            fx = textureFocalLengthX * scaleX,
            fy = textureFocalLengthY * scaleY,
            cx = texturePrincipalPointX * scaleX,
            cy = texturePrincipalPointY * scaleY,
            width = depthWidth,
            height = depthHeight,
        )
    }
}
