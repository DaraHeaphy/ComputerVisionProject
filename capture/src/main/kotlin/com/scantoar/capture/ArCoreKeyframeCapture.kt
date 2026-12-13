package com.scantoar.capture

import android.media.Image
import com.google.ar.core.Camera
import com.google.ar.core.CameraIntrinsics
import com.google.ar.core.Frame
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.NotYetAvailableException
import com.scantoar.shared.DepthFrame
import com.scantoar.shared.Intrinsics
import com.scantoar.shared.Keyframe

/** Turns one tracked ARCore frame into a [Keyframe]: CPU camera image, its intrinsics, the camera pose and optional raw depth. */
internal object ArCoreKeyframeCapture {
    /**
     * Call on the GL thread before the next ARCore frame update. A null result
     * means the frame has no tracked camera pose or its CPU image is unavailable.
     */
    fun tryCaptureKeyframe(
        arCoreFrame: Frame,
        keyframeId: Int,
        scanWorldFromOpenGlCameraMatrix: FloatArray,
        rawDepthCapture: ArCoreRawDepthCapture?,
    ): Keyframe? {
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
            buildKeyframeFromCpuCameraImage(
                cpuCameraImage,
                arCoreCamera,
                keyframeId,
                frameTimestampNanoseconds,
                scanWorldFromOpenGlCameraMatrix,
                rawDepthCapture?.tryCaptureDepthForKeyframe(arCoreFrame),
            )
        }
    }

    /** Packs the CPU image into gray and RGB planes and attaches its intrinsics, the pose in OpenCV axes and the depth frame. */
    private fun buildKeyframeFromCpuCameraImage(
        cpuCameraImage: Image,
        arCoreCamera: Camera,
        keyframeId: Int,
        frameTimestampNanoseconds: Long,
        scanWorldFromOpenGlCameraMatrix: FloatArray,
        depthFrame: DepthFrame?,
    ): Keyframe {
        val cpuImageIntrinsics = copyCpuImageIntrinsicsFromArCore(arCoreCamera.imageIntrinsics)
        val intrinsicsMatchCpuImageDimensions =
            cpuImageIntrinsics.width == cpuCameraImage.width && cpuImageIntrinsics.height == cpuCameraImage.height
        check(intrinsicsMatchCpuImageDimensions) {
            "ARCore image intrinsics do not match the acquired camera image dimensions."
        }

        val packedCameraPixels = Yuv420CameraImageConverter.copyToPackedLuminanceAndRgb(cpuCameraImage)
        return Keyframe(
            id = keyframeId,
            timestampNs = frameTimestampNanoseconds,
            gray = packedCameraPixels.luminanceBytes,
            rgb = packedCameraPixels.rgb888Bytes,
            intrinsics = cpuImageIntrinsics,
            arWorldFromCamera = convertCameraMatrixToOpenCvAxes(scanWorldFromOpenGlCameraMatrix),
            depth = depthFrame,
        )
    }

    /** Copies ARCore's CPU-image focal length, principal point and size into our [Intrinsics]. */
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

    /**
     * Converts a world-from-camera matrix from OpenGL camera axes (x right, y up, looking down -z) to OpenCV axes
     * (x right, y down, looking down +z) by negating the camera's y and z columns. The world frame and camera position are unchanged.
     */
    private fun convertCameraMatrixToOpenCvAxes(scanWorldFromOpenGlCameraMatrix: FloatArray): FloatArray {
        val columnMajorWorldFromOpenCvCamera = scanWorldFromOpenGlCameraMatrix.copyOf()

        // Change the camera basis only, preserving the world coordinate system and camera position.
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
