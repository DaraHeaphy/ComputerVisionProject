package com.scantoar.render

import android.content.Context
import android.opengl.Matrix
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import kotlin.math.atan2

/**
 * Two-finger twist turns the placed model about its vertical axis and pinch scales it. Only the gesture transform
 * changes, never the anchor, so the model keeps its place in the world. One-finger taps are left to the caller.
 *
 * Feed touch events on the UI thread and read the matrices on the GL thread.
 */
class ModelTwistAndPinchGestures(context: Context) {
    private val twistAndPinchAccumulator = TwistAndPinchAccumulator()

    val yawRotationAboutVerticalAxisRadians: Float get() = twistAndPinchAccumulator.yawRotationAboutVerticalAxisRadians

    val uniformScaleFactor: Float get() = twistAndPinchAccumulator.uniformScaleFactor

    val isShownAtMeasuredSize: Boolean get() = uniformScaleFactor == 1f

    private var currentTouchSequenceHadTwoFingers = false
    private val anchorFromModelMatrixScratch = FloatArray(16)

    private val pinchScaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                twistAndPinchAccumulator.applyPinchScaleFactorSnappingToMeasuredSize(detector.scaleFactor)
                return true
            }
        },
    )

    /**
     * Returns true for every event of a touch sequence in which a second finger has touched, up to and including
     * the last finger lifting, so the caller must not treat any of them as a tap.
     */
    fun handleTouchEventAndReportIfTwoFingerGesture(touchEvent: MotionEvent): Boolean {
        pinchScaleDetector.onTouchEvent(touchEvent)
        if (touchEvent.actionMasked == MotionEvent.ACTION_DOWN) currentTouchSequenceHadTwoFingers = false
        if (touchEvent.pointerCount >= 2) currentTouchSequenceHadTwoFingers = true

        when (touchEvent.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> twistAndPinchAccumulator.startTwistAtAngleBetweenFingers(
                measureAngleBetweenFirstTwoFingersRadians(touchEvent),
            )

            MotionEvent.ACTION_MOVE -> if (touchEvent.pointerCount >= 2) {
                twistAndPinchAccumulator.continueTwistToAngleBetweenFingers(
                    measureAngleBetweenFirstTwoFingersRadians(touchEvent),
                )
            }

            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> twistAndPinchAccumulator.endTwist()
        }
        return currentTouchSequenceHadTwoFingers
    }

    fun resetToMeasuredSizeAndOriginalRotation() = twistAndPinchAccumulator.resetToMeasuredSizeAndOriginalRotation()

    /** Writes rotationAboutY(yaw) x uniformScale into the 4x4 column-major destination. */
    fun writeAnchorFromModelMatrix(destinationAnchorFromModelMatrix: FloatArray) {
        val yawRotationDegrees = Math.toDegrees(yawRotationAboutVerticalAxisRadians.toDouble()).toFloat()
        Matrix.setIdentityM(destinationAnchorFromModelMatrix, 0)
        Matrix.rotateM(destinationAnchorFromModelMatrix, 0, yawRotationDegrees, 0f, 1f, 0f)
        Matrix.scaleM(destinationAnchorFromModelMatrix, 0, uniformScaleFactor, uniformScaleFactor, uniformScaleFactor)
    }

    /** worldFromModel = worldFromAnchor x anchorFromModel; the result is what ScannedModelRenderer.drawModel takes. */
    fun writeWorldFromModelMatrix(worldFromAnchorMatrix: FloatArray, destinationWorldFromModelMatrix: FloatArray) {
        writeAnchorFromModelMatrix(anchorFromModelMatrixScratch)
        Matrix.multiplyMM(destinationWorldFromModelMatrix, 0, worldFromAnchorMatrix, 0, anchorFromModelMatrixScratch, 0)
    }

    private fun measureAngleBetweenFirstTwoFingersRadians(touchEvent: MotionEvent): Float =
        atan2(touchEvent.getY(1) - touchEvent.getY(0), touchEvent.getX(1) - touchEvent.getX(0))

    companion object {
        const val MINIMUM_UNIFORM_SCALE_FACTOR = TwistAndPinchAccumulator.MINIMUM_UNIFORM_SCALE_FACTOR
        const val MAXIMUM_UNIFORM_SCALE_FACTOR = TwistAndPinchAccumulator.MAXIMUM_UNIFORM_SCALE_FACTOR
        const val SNAP_TO_MEASURED_SIZE_TOLERANCE = TwistAndPinchAccumulator.SNAP_TO_MEASURED_SIZE_TOLERANCE
    }
}
