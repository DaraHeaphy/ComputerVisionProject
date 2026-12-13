package com.scantoar.render

import kotlin.math.PI
import kotlin.math.abs

/**
 * Two-finger twist and pinch maths for a placed model, kept free of Android types so it can be tested on a laptop.
 * Updated on the UI thread and read on the GL thread.
 */
internal class TwistAndPinchAccumulator {
    @Volatile
    var yawRotationAboutVerticalAxisRadians = 0f
        private set

    @Volatile
    var uniformScaleFactor = 1f
        private set

    // Pinch steps are multiplied into this unsnapped value; snapping it directly would undo every small step near 1.
    private var accumulatedPinchScaleFactor = 1f
    private var angleBetweenTwoFingersAtLastEventRadians: Float? = null

    fun applyPinchScaleFactorSnappingToMeasuredSize(pinchScaleFactorSinceLastEvent: Float) {
        accumulatedPinchScaleFactor = (accumulatedPinchScaleFactor * pinchScaleFactorSinceLastEvent).coerceIn(
            MINIMUM_UNIFORM_SCALE_FACTOR, MAXIMUM_UNIFORM_SCALE_FACTOR,
        )
        val isCloseToMeasuredSize = abs(accumulatedPinchScaleFactor - 1f) < SNAP_TO_MEASURED_SIZE_TOLERANCE
        uniformScaleFactor = if (isCloseToMeasuredSize) 1f else accumulatedPinchScaleFactor
    }

    fun startTwistAtAngleBetweenFingers(angleBetweenTwoFingersRadians: Float) {
        angleBetweenTwoFingersAtLastEventRadians = angleBetweenTwoFingersRadians
    }

    fun continueTwistToAngleBetweenFingers(angleBetweenTwoFingersNowRadians: Float) {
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

    fun endTwist() {
        angleBetweenTwoFingersAtLastEventRadians = null
    }

    fun resetToMeasuredSizeAndOriginalRotation() {
        yawRotationAboutVerticalAxisRadians = 0f
        accumulatedPinchScaleFactor = 1f
        uniformScaleFactor = 1f
    }

    companion object {
        const val MINIMUM_UNIFORM_SCALE_FACTOR = 0.25f
        const val MAXIMUM_UNIFORM_SCALE_FACTOR = 4f
        const val SNAP_TO_MEASURED_SIZE_TOLERANCE = 0.05f
    }
}
