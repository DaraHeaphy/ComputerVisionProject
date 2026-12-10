package com.scantoar.capture

import android.opengl.Matrix
import com.google.ar.core.Frame
import com.google.ar.core.Pose
import com.google.ar.core.TrackingState
import com.scantoar.shared.Keyframe
import com.scantoar.shared.ScanVolume
import kotlin.math.abs
import kotlin.math.cos

internal class CapturedScan(
    val scanVolume: ScanVolume,
    val keyframesInCaptureOrder: List<Keyframe>,
)

internal data class KeyframeScanProgress(
    val capturedKeyframeCount: Int,
    val isCapturing: Boolean,
    val newlyCompletedScan: CapturedScan? = null,
)

/** Call from the GL thread so scan commands and ARCore frame updates run in order. */
internal class KeyframeScanCapture {
    private val capturedKeyframes = mutableListOf<Keyframe>()
    private var scanVolumeAtStart: ScanVolume? = null
    private var rawDepthCapture: ArCoreRawDepthCapture? = null
    private var objectFromLastAcceptedCameraPose: Pose? = null

    var isCapturing = false
        private set

    fun startNewScan(scanVolume: ScanVolume, isRawDepthEnabled: Boolean): KeyframeScanProgress {
        capturedKeyframes.clear()
        scanVolumeAtStart = scanVolume
        rawDepthCapture = if (isRawDepthEnabled) ArCoreRawDepthCapture() else null
        objectFromLastAcceptedCameraPose = null
        isCapturing = true
        return KeyframeScanProgress(capturedKeyframes.size, isCapturing)
    }

    fun finishScan(): KeyframeScanProgress? {
        if (!isCapturing) return null
        isCapturing = false

        val capturedKeyframeCount = capturedKeyframes.size
        val scanVolume = scanVolumeAtStart
        val completedScan = if (scanVolume != null && capturedKeyframes.isNotEmpty()) {
            CapturedScan(scanVolume, capturedKeyframes.toList())
        } else {
            null
        }

        // The snapshot owns the completed frame list while the writer runs on a different thread.
        capturedKeyframes.clear()
        scanVolumeAtStart = null
        rawDepthCapture = null
        objectFromLastAcceptedCameraPose = null
        return KeyframeScanProgress(capturedKeyframeCount, isCapturing, completedScan)
    }

    fun captureKeyframeIfCameraMoved(
        arCoreFrame: Frame,
        currentWorldFromObjectPose: Pose,
    ): KeyframeScanProgress? {
        if (!isCapturing) return null
        val referenceScanVolume = scanVolumeAtStart ?: return null
        val selectedObjectFromCameraPose =
            selectObjectFromCameraPoseForFirstOrMovedFrame(arCoreFrame, currentWorldFromObjectPose) ?: return null
        val nextKeyframeId = capturedKeyframes.size
        val acceptedKeyframe = ArCoreKeyframeCapture.tryCaptureKeyframe(
            arCoreFrame,
            keyframeId = nextKeyframeId,
            scanWorldFromOpenGlCameraMatrix = buildScanWorldFromCameraMatrix(
                referenceScanVolume,
                selectedObjectFromCameraPose,
            ),
            rawDepthCapture = rawDepthCapture,
        ) ?: return null

        capturedKeyframes.add(acceptedKeyframe)
        objectFromLastAcceptedCameraPose = selectedObjectFromCameraPose
        if (capturedKeyframes.size == MAX_KEYFRAMES_PER_SCAN) return finishScan()
        return KeyframeScanProgress(capturedKeyframes.size, isCapturing)
    }

    private fun selectObjectFromCameraPoseForFirstOrMovedFrame(
        arCoreFrame: Frame,
        currentWorldFromObjectPose: Pose,
    ): Pose? {
        val frameTimestampNanoseconds = arCoreFrame.timestamp
        if (frameTimestampNanoseconds == 0L) return null

        val lastAcceptedKeyframeTimestampNanoseconds = capturedKeyframes.lastOrNull()?.timestampNs
        if (
            lastAcceptedKeyframeTimestampNanoseconds != null &&
            frameTimestampNanoseconds <= lastAcceptedKeyframeTimestampNanoseconds
        ) {
            return null
        }

        val arCoreCamera = arCoreFrame.camera
        if (arCoreCamera.trackingState != TrackingState.TRACKING) return null

        // ARCore can refine its world origin. Compare motion relative to the same physical anchor across frames.
        val objectFromCurrentCameraPose = currentWorldFromObjectPose.inverse().compose(arCoreCamera.pose)
        val objectFromLastCameraPose = objectFromLastAcceptedCameraPose ?: return objectFromCurrentCameraPose
        if (
            cameraTranslationReachesKeyframeThreshold(objectFromLastCameraPose, objectFromCurrentCameraPose) ||
            cameraRotationReachesKeyframeThreshold(objectFromLastCameraPose, objectFromCurrentCameraPose)
        ) {
            return objectFromCurrentCameraPose
        }
        return null
    }

    private fun buildScanWorldFromCameraMatrix(scanVolume: ScanVolume, objectFromCameraPose: Pose): FloatArray {
        val objectFromCameraMatrix = FloatArray(16)
        objectFromCameraPose.toMatrix(objectFromCameraMatrix, 0)
        val scanWorldFromCameraMatrix = FloatArray(16)
        Matrix.multiplyMM(scanWorldFromCameraMatrix, 0, scanVolume.worldFromObject, 0, objectFromCameraMatrix, 0)
        return scanWorldFromCameraMatrix
    }

    private fun cameraTranslationReachesKeyframeThreshold(
        cameraPoseForLastKeyframe: Pose,
        cameraPoseForCurrentFrame: Pose,
    ): Boolean {
        val cameraDeltaXMetres = cameraPoseForCurrentFrame.tx() - cameraPoseForLastKeyframe.tx()
        val cameraDeltaYMetres = cameraPoseForCurrentFrame.ty() - cameraPoseForLastKeyframe.ty()
        val cameraDeltaZMetres = cameraPoseForCurrentFrame.tz() - cameraPoseForLastKeyframe.tz()
        val cameraTranslationMetresSquared = cameraDeltaXMetres * cameraDeltaXMetres +
            cameraDeltaYMetres * cameraDeltaYMetres + cameraDeltaZMetres * cameraDeltaZMetres
        return cameraTranslationMetresSquared >= MIN_TRANSLATION_METRES_SQUARED
    }

    private fun cameraRotationReachesKeyframeThreshold(
        cameraPoseForLastKeyframe: Pose,
        cameraPoseForCurrentFrame: Pose,
    ): Boolean {
        val rotationQuaternionDotProduct = cameraPoseForLastKeyframe.qx() * cameraPoseForCurrentFrame.qx() +
            cameraPoseForLastKeyframe.qy() * cameraPoseForCurrentFrame.qy() +
            cameraPoseForLastKeyframe.qz() * cameraPoseForCurrentFrame.qz() +
            cameraPoseForLastKeyframe.qw() * cameraPoseForCurrentFrame.qw()
        // Opposite quaternion signs represent the same rotation. The absolute dot product is cos(angle / 2).
        return abs(rotationQuaternionDotProduct) <= ROTATION_THRESHOLD_HALF_ANGLE_COSINE
    }

    private companion object {
        const val MAX_KEYFRAMES_PER_SCAN = 128
        const val MIN_TRANSLATION_METRES = 0.05f
        const val MIN_TRANSLATION_METRES_SQUARED = MIN_TRANSLATION_METRES * MIN_TRANSLATION_METRES
        const val MIN_ROTATION_DEGREES = 10.0
        val ROTATION_THRESHOLD_HALF_ANGLE_COSINE = cos(Math.toRadians(MIN_ROTATION_DEGREES / 2.0)).toFloat()
    }
}
