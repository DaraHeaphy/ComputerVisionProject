package com.scantoar.render

import android.content.Context
import android.opengl.Matrix
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/**
 * Two-finger twist turns the placed model about its vertical axis and pinch scales it. Only the gesture transform
 * changes, never the anchor, so the model keeps its place in the world. One-finger taps are left to the caller.
 *
 * Feed touch events on the UI thread and read the matrices on the GL thread.
 */
class ModelTwistAndPinchGestures(context: Context) {
    @Volatile
    var yawRotationAboutVerticalAxisRadians = 0f
        private set

    @Volatile
    var uniformScaleFactor = 1f
        private set

    val isShownAtMeasuredSize: Boolean get() = uniformScaleFactor == 1f

    private var angleBetweenTwoFingersAtLastEventRadians: Float? = null

    private val pinchScaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                applyPinchScaleFactorSnappingToMeasuredSize(detector.scaleFactor)
                return true
            }
        },
    )

    /** Returns true when the event belongs to a two-finger gesture, so the caller must not treat it as a tap. */
    fun handleTouchEventAndReportIfTwoFingerGesture(touchEvent: MotionEvent): Boolean {
        pinchScaleDetector.onTouchEvent(touchEvent)
        if (touchEvent.pointerCount < 2) {
            angleBetweenTwoFingersAtLastEventRadians = null
            return false
        }
        when (touchEvent.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> angleBetweenTwoFingersAtLastEventRadians =
                measureAngleBetweenFirstTwoFingersRadians(touchEvent)

            MotionEvent.ACTION_MOVE -> applyTwistSinceLastEvent(measureAngleBetweenFirstTwoFingersRadians(touchEvent))
            MotionEvent.ACTION_POINTER_UP -> angleBetweenTwoFingersAtLastEventRadians = null
        }
        return true
    }

    fun resetToMeasuredSizeAndOriginalRotation() {
        yawRotationAboutVerticalAxisRadians = 0f
        uniformScaleFactor = 1f
    }

    /** Writes rotationAboutY(yaw) x uniformScale into the 4x4 column-major destination. */
    fun writeAnchorFromModelMatrix(destinationAnchorFromModelMatrix: FloatArray) {
        val yawRotationDegrees = Math.toDegrees(yawRotationAboutVerticalAxisRadians.toDouble()).toFloat()
        Matrix.setIdentityM(destinationAnchorFromModelMatrix, 0)
        Matrix.rotateM(destinationAnchorFromModelMatrix, 0, yawRotationDegrees, 0f, 1f, 0f)
        Matrix.scaleM(destinationAnchorFromModelMatrix, 0, uniformScaleFactor, uniformScaleFactor, uniformScaleFactor)
    }

    /** worldFromModel = worldFromAnchor x anchorFromModel; the result is what ModelPointRenderer.drawModel takes. */
    fun writeWorldFromModelMatrix(worldFromAnchorMatrix: FloatArray, destinationWorldFromModelMatrix: FloatArray) {
        writeAnchorFromModelMatrix(anchorFromModelMatrixScratch)
        Matrix.multiplyMM(destinationWorldFromModelMatrix, 0, worldFromAnchorMatrix, 0, anchorFromModelMatrixScratch, 0)
    }

    private val anchorFromModelMatrixScratch = FloatArray(16)

    private fun applyPinchScaleFactorSnappingToMeasuredSize(pinchScaleFactorSinceLastEvent: Float) {
        val unsnappedScaleFactor = (uniformScaleFactor * pinchScaleFactorSinceLastEvent).coerceIn(
            MINIMUM_UNIFORM_SCALE_FACTOR, MAXIMUM_UNIFORM_SCALE_FACTOR
        )
        val isCloseToMeasuredSize = abs(unsnappedScaleFactor - 1f) < SNAP_TO_MEASURED_SIZE_TOLERANCE
        uniformScaleFactor = if (isCloseToMeasuredSize) 1f else unsnappedScaleFactor
    }

    private fun applyTwistSinceLastEvent(angleBetweenTwoFingersNowRadians: Float) {
        val angleBetweenTwoFingersBeforeRadians = angleBetweenTwoFingersAtLastEventRadians
        angleBetweenTwoFingersAtLastEventRadians = angleBetweenTwoFingersNowRadians
        if (angleBetweenTwoFingersBeforeRadians == null) return

        // atan2 jumps from +pi to -pi when the fingers cross the screen's horizontal; wrapping keeps the step small.
        var twistStepRadians = angleBetweenTwoFingersNowRadians - angleBetweenTwoFingersBeforeRadians
        if (twistStepRadians > PI) twistStepRadians -= (2 * PI).toFloat()
        if (twistStepRadians < -PI) twistStepRadians += (2 * PI).toFloat()

        // Screen y points down, so a clockwise finger twist is a positive step; the model should turn clockwise too.
        yawRotationAboutVerticalAxisRadians -= twistStepRadians
    }

    private fun measureAngleBetweenFirstTwoFingersRadians(touchEvent: MotionEvent): Float =
        atan2(touchEvent.getY(1) - touchEvent.getY(0), touchEvent.getX(1) - touchEvent.getX(0))

    companion object {
        const val MINIMUM_UNIFORM_SCALE_FACTOR = 0.25f
        const val MAXIMUM_UNIFORM_SCALE_FACTOR = 4f
        const val SNAP_TO_MEASURED_SIZE_TOLERANCE = 0.05f
    }
}
