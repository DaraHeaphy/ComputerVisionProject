package com.scantoar.capture

import com.google.ar.core.CameraIntrinsics
import com.google.ar.core.Frame
import com.google.ar.core.Pose
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.NotYetAvailableException
import com.scantoar.shared.Intrinsics
import com.scantoar.shared.Keyframe

internal object ArCoreKeyframeCapture {
    /**
     * Call on the GL thread before the next ARCore frame update. A null result
     * means the frame has no tracked camera pose or its CPU image is unavailable.
     */
    fun tryCaptureKeyframe(arCoreFrame: Frame, keyframeId: Int): Keyframe? {
        val frameTimestampNanoseconds = arCoreFrame.timestamp
        val arCoreCamera = arCoreFrame.camera
        if (frameTimestampNanoseconds == 0L || arCoreCamera.trackingState != TrackingState.TRACKING) {
            return null
        }

        val acquiredCpuCameraImage = try {
            arCoreFrame.acquireCameraImage()
        } catch (_: NotYetAvailableException) {
            return null
        }

        return acquiredCpuCameraImage.use { cpuCameraImage ->
            val cpuImageIntrinsics = copyCpuImageIntrinsicsFromArCore(arCoreCamera.imageIntrinsics)
            val intrinsicsMatchCpuImageDimensions =
                cpuImageIntrinsics.width == cpuCameraImage.width && cpuImageIntrinsics.height == cpuCameraImage.height
            check(intrinsicsMatchCpuImageDimensions) {
                "ARCore image intrinsics do not match the acquired camera image dimensions."
            }

            val packedCameraPixels = Yuv420CameraImageConverter.copyToPackedLuminanceAndRgb(cpuCameraImage)
            val worldFromOpenCvCameraMatrix = convertOpenGlPoseToWorldFromOpenCvCameraMatrix(arCoreCamera.pose)
            Keyframe(
                id = keyframeId,
                timestampNs = frameTimestampNanoseconds,
                gray = packedCameraPixels.luminanceBytes,
                rgb = packedCameraPixels.rgb888Bytes,
                intrinsics = cpuImageIntrinsics,
                arWorldFromCamera = worldFromOpenCvCameraMatrix,
            )
        }
    }

    private fun copyCpuImageIntrinsicsFromArCore(arCoreImageIntrinsics: CameraIntrinsics): Intrinsics {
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

    private fun convertOpenGlPoseToWorldFromOpenCvCameraMatrix(worldFromOpenGlCameraPose: Pose): FloatArray {
        val columnMajorWorldFromOpenCvCamera = FloatArray(CAMERA_POSE_MATRIX_DIMENSION * CAMERA_POSE_MATRIX_DIMENSION)
        worldFromOpenGlCameraPose.toMatrix(columnMajorWorldFromOpenCvCamera, 0)

        // Flip the camera Y and Z basis columns. The world-space translation stays the same.
        for (matrixRow in 0 until CAMERA_POSE_MATRIX_DIMENSION) {
            val cameraYAxisElementIndex = CAMERA_Y_AXIS_COLUMN_OFFSET + matrixRow
            val cameraZAxisElementIndex = CAMERA_Z_AXIS_COLUMN_OFFSET + matrixRow
            columnMajorWorldFromOpenCvCamera[cameraYAxisElementIndex] =
                -columnMajorWorldFromOpenCvCamera[cameraYAxisElementIndex]
            columnMajorWorldFromOpenCvCamera[cameraZAxisElementIndex] =
                -columnMajorWorldFromOpenCvCamera[cameraZAxisElementIndex]
        }
        return columnMajorWorldFromOpenCvCamera
    }

    private const val CAMERA_POSE_MATRIX_DIMENSION = 4
    private const val CAMERA_Y_AXIS_COLUMN_OFFSET = CAMERA_POSE_MATRIX_DIMENSION
    private const val CAMERA_Z_AXIS_COLUMN_OFFSET = 2 * CAMERA_POSE_MATRIX_DIMENSION
}
