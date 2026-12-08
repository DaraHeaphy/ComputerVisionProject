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
    private var cameraPoseAtLastAcceptedKeyframe: Pose? = null
    private var isCapturing = false

    fun startNewScan(): KeyframeScanProgress {
        capturedKeyframes.clear()
        cameraPoseAtLastAcceptedKeyframe = null
        isCapturing = true
        return KeyframeScanProgress(capturedKeyframes.size, isCapturing)
    }

    fun finishScan(): KeyframeScanProgress {
        isCapturing = false
        return KeyframeScanProgress(capturedKeyframes.size, isCapturing)
    }

    /** The first accepted frame establishes the motion baseline for the scan. */
    fun captureKeyframeIfCameraMoved(arCoreFrame: Frame): KeyframeScanProgress? {
        if (!isCapturing) return null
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

        val cameraPoseForCurrentFrame = arCoreCamera.pose
        val cameraPoseForLastKeyframe = cameraPoseAtLastAcceptedKeyframe
        if (
            cameraPoseForLastKeyframe != null &&
            !cameraMotionSinceLastKeyframeMeetsThreshold(cameraPoseForLastKeyframe, cameraPoseForCurrentFrame)
        ) {
            return null
        }

        val nextKeyframeId = capturedKeyframes.size
        val acceptedKeyframe = ArCoreKeyframeCapture.tryCaptureKeyframe(arCoreFrame, keyframeId = nextKeyframeId)
            ?: return null
        capturedKeyframes.add(acceptedKeyframe)
        cameraPoseAtLastAcceptedKeyframe = cameraPoseForCurrentFrame

        if (capturedKeyframes.size == MAX_KEYFRAMES_PER_SCAN) return finishScan()
        return KeyframeScanProgress(capturedKeyframes.size, isCapturing)
    }

    private fun cameraMotionSinceLastKeyframeMeetsThreshold(
        cameraPoseForLastKeyframe: Pose,
        cameraPoseForCurrentFrame: Pose,
    ): Boolean {
        val cameraDeltaXMetres = cameraPoseForCurrentFrame.tx() - cameraPoseForLastKeyframe.tx()
        val cameraDeltaYMetres = cameraPoseForCurrentFrame.ty() - cameraPoseForLastKeyframe.ty()
        val cameraDeltaZMetres = cameraPoseForCurrentFrame.tz() - cameraPoseForLastKeyframe.tz()
        val cameraTranslationMetresSquared = cameraDeltaXMetres * cameraDeltaXMetres +
            cameraDeltaYMetres * cameraDeltaYMetres + cameraDeltaZMetres * cameraDeltaZMetres
        if (cameraTranslationMetresSquared >= MIN_TRANSLATION_METRES_SQUARED) return true

        val rotationQuaternionDotProduct = cameraPoseForLastKeyframe.qx() * cameraPoseForCurrentFrame.qx() +
            cameraPoseForLastKeyframe.qy() * cameraPoseForCurrentFrame.qy() +
            cameraPoseForLastKeyframe.qz() * cameraPoseForCurrentFrame.qz() +
            cameraPoseForLastKeyframe.qw() * cameraPoseForCurrentFrame.qw()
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
