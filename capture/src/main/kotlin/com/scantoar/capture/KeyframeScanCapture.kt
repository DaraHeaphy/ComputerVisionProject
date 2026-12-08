package com.scantoar.capture

import com.google.ar.core.Frame
import com.google.ar.core.Pose
import com.google.ar.core.TrackingState
import com.scantoar.shared.Keyframe
import kotlin.math.abs
import kotlin.math.cos

internal data class KeyframeScanProgress(
    val capturedKeyframeCount: Int,
    val isCapturing: Boolean,
)

/** Call from the GL thread so scan commands and ARCore frame updates run in order. */
internal class KeyframeScanCapture {
    private val capturedKeyframes = mutableListOf<Keyframe>()
    private var lastCapturedCameraPose: Pose? = null
    private var isCapturing = false

    fun startNewScan(): KeyframeScanProgress {
        capturedKeyframes.clear()
        lastCapturedCameraPose = null
        isCapturing = true
        return KeyframeScanProgress(capturedKeyframes.size, isCapturing)
    }

    fun finishScan(): KeyframeScanProgress {
        isCapturing = false
        return KeyframeScanProgress(capturedKeyframes.size, isCapturing)
    }

    fun captureKeyframeIfCameraMoved(arCoreFrame: Frame): KeyframeScanProgress? {
        if (!isCapturing || arCoreFrame.timestamp == 0L) return null
        val lastCapturedKeyframe = capturedKeyframes.lastOrNull()
        if (lastCapturedKeyframe != null && arCoreFrame.timestamp <= lastCapturedKeyframe.timestampNs) return null

        val arCoreCamera = arCoreFrame.camera
        if (arCoreCamera.trackingState != TrackingState.TRACKING) return null

        val currentCameraPose = arCoreCamera.pose
        val previousCameraPose = lastCapturedCameraPose
        if (previousCameraPose != null && !cameraMotionMeetsKeyframeThreshold(previousCameraPose, currentCameraPose)) {
            return null
        }

        val capturedKeyframe = ArCoreKeyframeCapture.tryCaptureKeyframe(arCoreFrame, keyframeId = capturedKeyframes.size)
            ?: return null
        capturedKeyframes.add(capturedKeyframe)
        lastCapturedCameraPose = currentCameraPose

        if (capturedKeyframes.size == MAX_KEYFRAMES_PER_SCAN) return finishScan()
        return KeyframeScanProgress(capturedKeyframes.size, isCapturing)
    }

    private fun cameraMotionMeetsKeyframeThreshold(previousCameraPose: Pose, currentCameraPose: Pose): Boolean {
        val cameraDeltaXMetres = currentCameraPose.tx() - previousCameraPose.tx()
        val cameraDeltaYMetres = currentCameraPose.ty() - previousCameraPose.ty()
        val cameraDeltaZMetres = currentCameraPose.tz() - previousCameraPose.tz()
        val cameraTranslationMetresSquared = cameraDeltaXMetres * cameraDeltaXMetres +
            cameraDeltaYMetres * cameraDeltaYMetres + cameraDeltaZMetres * cameraDeltaZMetres
        if (cameraTranslationMetresSquared >= MIN_TRANSLATION_METRES_SQUARED) return true

        val rotationQuaternionDotProduct = previousCameraPose.qx() * currentCameraPose.qx() +
            previousCameraPose.qy() * currentCameraPose.qy() +
            previousCameraPose.qz() * currentCameraPose.qz() +
            previousCameraPose.qw() * currentCameraPose.qw()
        // Opposite quaternion signs represent the same rotation. The absolute dot product is cos(angle / 2).
        return abs(rotationQuaternionDotProduct) <= ROTATION_THRESHOLD_HALF_ANGLE_COSINE
    }

    private companion object {
        const val MAX_KEYFRAMES_PER_SCAN = 40
        const val MIN_TRANSLATION_METRES = 0.05f
        const val MIN_TRANSLATION_METRES_SQUARED = MIN_TRANSLATION_METRES * MIN_TRANSLATION_METRES
        const val MIN_ROTATION_DEGREES = 10.0
        val ROTATION_THRESHOLD_HALF_ANGLE_COSINE = cos(Math.toRadians(MIN_ROTATION_DEGREES / 2.0)).toFloat()
    }
}
