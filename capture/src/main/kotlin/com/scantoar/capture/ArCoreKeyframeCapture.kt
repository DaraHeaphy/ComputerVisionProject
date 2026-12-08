package com.scantoar.capture

import com.google.ar.core.CameraIntrinsics
import com.google.ar.core.Frame
import com.google.ar.core.Pose
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.NotYetAvailableException
import com.scantoar.shared.Intrinsics
import com.scantoar.shared.Keyframe

internal object ArCoreKeyframeCapture {
    /** Call on the GL thread before the next ARCore frame update. */
    fun tryCaptureKeyframe(arCoreFrame: Frame, keyframeId: Int): Keyframe? {
        val frameTimestampNanoseconds = arCoreFrame.timestamp
        val arCoreCamera = arCoreFrame.camera
        if (frameTimestampNanoseconds == 0L || arCoreCamera.trackingState != TrackingState.TRACKING) {
            return null
        }

        val cameraCpuImage = try {
            arCoreFrame.acquireCameraImage()
        } catch (_: NotYetAvailableException) {
            return null
        }

        return cameraCpuImage.use { acquiredCameraImage ->
            val sensorImageIntrinsics = copySensorImageIntrinsics(arCoreCamera.imageIntrinsics)
            check(
                sensorImageIntrinsics.width == acquiredCameraImage.width &&
                    sensorImageIntrinsics.height == acquiredCameraImage.height,
            ) { "ARCore image intrinsics do not match the acquired camera image dimensions." }

            val packedCameraPixels = Yuv420CameraImageConverter.copyToPackedLuminanceAndRgb(acquiredCameraImage)
            Keyframe(
                id = keyframeId,
                timestampNs = frameTimestampNanoseconds,
                gray = packedCameraPixels.luminanceBytes,
                rgb = packedCameraPixels.rgb888Bytes,
                intrinsics = sensorImageIntrinsics,
                arWorldFromCamera = convertPhysicalCameraPoseToOpenCvAxes(arCoreCamera.pose),
            )
        }
    }

    private fun copySensorImageIntrinsics(arCoreImageIntrinsics: CameraIntrinsics): Intrinsics {
        val (focalLengthXPixels, focalLengthYPixels) = arCoreImageIntrinsics.focalLength
        val (principalPointXPixels, principalPointYPixels) = arCoreImageIntrinsics.principalPoint
        val (imageWidthPixels, imageHeightPixels) = arCoreImageIntrinsics.imageDimensions
        return Intrinsics(
            fx = focalLengthXPixels,
            fy = focalLengthYPixels,
            cx = principalPointXPixels,
            cy = principalPointYPixels,
            width = imageWidthPixels,
            height = imageHeightPixels,
        )
    }

    private fun convertPhysicalCameraPoseToOpenCvAxes(worldFromOpenGlCameraPose: Pose): FloatArray {
        val worldFromOpenCvCameraMatrix = FloatArray(4 * 4)
        worldFromOpenGlCameraPose.toMatrix(worldFromOpenCvCameraMatrix, 0)

        // Flip the camera Y and Z basis columns. The world-space translation stays the same.
        for (matrixRow in 0 until 4) {
            val cameraYAxisColumnIndex = 4 + matrixRow
            val cameraZAxisColumnIndex = 8 + matrixRow
            worldFromOpenCvCameraMatrix[cameraYAxisColumnIndex] = -worldFromOpenCvCameraMatrix[cameraYAxisColumnIndex]
            worldFromOpenCvCameraMatrix[cameraZAxisColumnIndex] = -worldFromOpenCvCameraMatrix[cameraZAxisColumnIndex]
        }
        return worldFromOpenCvCameraMatrix
    }
}
