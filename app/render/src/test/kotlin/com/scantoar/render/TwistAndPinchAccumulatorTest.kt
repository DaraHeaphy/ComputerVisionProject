package com.scantoar.render

import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

class TwistAndPinchAccumulatorTest {
    private val twistAndPinchAccumulator = TwistAndPinchAccumulator()
    private val floatTolerance = 1e-4f

    @Test
    fun slowPinchMadeOfSmallStepsEscapesTheSnapToMeasuredSize() {
        repeat(20) { twistAndPinchAccumulator.applyPinchScaleFactorSnappingToMeasuredSize(1.01f) }

        val expectedScaleFactor = Math.pow(1.01, 20.0).toFloat()
        assertEquals(expectedScaleFactor, twistAndPinchAccumulator.uniformScaleFactor, floatTolerance)
    }

    @Test
    fun pinchEndingCloseToMeasuredSizeSnapsToExactlyOne() {
        twistAndPinchAccumulator.applyPinchScaleFactorSnappingToMeasuredSize(1.03f)
        assertEquals(1f, twistAndPinchAccumulator.uniformScaleFactor)

        twistAndPinchAccumulator.applyPinchScaleFactorSnappingToMeasuredSize(0.95f)
        assertEquals(1f, twistAndPinchAccumulator.uniformScaleFactor)
    }

    @Test
    fun pinchIsClampedAndPinchingBackStartsFromTheClampedValue() {
        twistAndPinchAccumulator.applyPinchScaleFactorSnappingToMeasuredSize(10f)
        assertEquals(TwistAndPinchAccumulator.MAXIMUM_UNIFORM_SCALE_FACTOR, twistAndPinchAccumulator.uniformScaleFactor)

        twistAndPinchAccumulator.applyPinchScaleFactorSnappingToMeasuredSize(0.5f)
        assertEquals(TwistAndPinchAccumulator.MAXIMUM_UNIFORM_SCALE_FACTOR / 2, twistAndPinchAccumulator.uniformScaleFactor)

        twistAndPinchAccumulator.applyPinchScaleFactorSnappingToMeasuredSize(0.001f)
        assertEquals(TwistAndPinchAccumulator.MINIMUM_UNIFORM_SCALE_FACTOR, twistAndPinchAccumulator.uniformScaleFactor)
    }

    @Test
    fun clockwiseFingerTwistTurnsTheModelByTheSameAngleTheOtherWayInYaw() {
        twistAndPinchAccumulator.startTwistAtAngleBetweenFingers(0.2f)
        twistAndPinchAccumulator.continueTwistToAngleBetweenFingers(0.5f)

        assertEquals(-0.3f, twistAndPinchAccumulator.yawRotationAboutVerticalAxisRadians, floatTolerance)
    }

    @Test
    fun twistAcrossTheAtan2JumpFromPlusPiToMinusPiIsASmallStep() {
        val justBelowPlusPi = (PI - 0.05).toFloat()
        val justAboveMinusPi = (-PI + 0.05).toFloat()
        twistAndPinchAccumulator.startTwistAtAngleBetweenFingers(justBelowPlusPi)
        twistAndPinchAccumulator.continueTwistToAngleBetweenFingers(justAboveMinusPi)

        assertEquals(-0.1f, twistAndPinchAccumulator.yawRotationAboutVerticalAxisRadians, floatTolerance)
    }

    @Test
    fun fingerAngleChangesAfterTheTwistEndsDoNotTurnTheModel() {
        twistAndPinchAccumulator.continueTwistToAngleBetweenFingers(1f)
        twistAndPinchAccumulator.startTwistAtAngleBetweenFingers(0f)
        twistAndPinchAccumulator.endTwist()
        twistAndPinchAccumulator.continueTwistToAngleBetweenFingers(1f)

        assertEquals(0f, twistAndPinchAccumulator.yawRotationAboutVerticalAxisRadians)
    }

    @Test
    fun resetReturnsToMeasuredSizeAndOriginalRotation() {
        twistAndPinchAccumulator.applyPinchScaleFactorSnappingToMeasuredSize(2f)
        twistAndPinchAccumulator.startTwistAtAngleBetweenFingers(0f)
        twistAndPinchAccumulator.continueTwistToAngleBetweenFingers(1f)

        twistAndPinchAccumulator.resetToMeasuredSizeAndOriginalRotation()
        twistAndPinchAccumulator.applyPinchScaleFactorSnappingToMeasuredSize(1.03f)

        assertEquals(0f, twistAndPinchAccumulator.yawRotationAboutVerticalAxisRadians)
        assertEquals(1f, twistAndPinchAccumulator.uniformScaleFactor)
    }
}
