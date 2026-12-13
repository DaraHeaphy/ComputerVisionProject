package com.scantoar.session

import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.scantoar.render.TwistAndPinchAccumulator
import kotlin.math.atan2

/**
 * Turns touches on the camera preview into scan-box gestures: tap to place, long-press and drag to move,
 * two-finger twist to rotate, and one-finger scroll (used to orbit the review preview).
 *
 * @param onHold called on a long press; return true to start dragging from that point.
 */
internal class ScanVolumeTouchControls(
    cameraPreview: View,
    onTap: (ScanVolumeScreenPoint) -> Unit,
    onHold: (ScanVolumeScreenPoint) -> Boolean,
    private val onDragMove: (ScanVolumeScreenPoint) -> Unit,
    private val onDragEnd: (releasePoint: ScanVolumeScreenPoint?) -> Unit,
    private val onTwist: (deltaYawRadians: Float) -> Unit,
    onScroll: (offsetXPixels: Float, offsetYPixels: Float) -> Unit,
) {
    private val twist = TwistAndPinchAccumulator()
    private var hasTwoFingerTouch = false
    private val touchSlopPixels = ViewConfiguration.get(cameraPreview.context).scaledTouchSlop
    private var dragStartPoint: ScanVolumeScreenPoint? = null
    private var hasMovedPastTouchSlop = false

    private val gestureDetector = GestureDetector(
        cameraPreview.context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(event: MotionEvent): Boolean = true

            override fun onSingleTapUp(event: MotionEvent): Boolean {
                cameraPreview.performClick()
                onTap(screenPointFrom(event))
                return true
            }

            override fun onLongPress(event: MotionEvent) {
                val holdPoint = screenPointFrom(event)
                if (onHold(holdPoint)) dragStartPoint = holdPoint
            }

            override fun onScroll(
                start: MotionEvent?, current: MotionEvent, distanceX: Float, distanceY: Float,
            ): Boolean {
                onScroll(distanceX, distanceY)
                return true
            }
        },
    )

    init {
        cameraPreview.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) hasTwoFingerTouch = false
            if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && !hasTwoFingerTouch) {
                hasTwoFingerTouch = true
                MotionEvent.obtain(event).also { cancelledEvent ->
                    cancelledEvent.action = MotionEvent.ACTION_CANCEL
                    gestureDetector.onTouchEvent(cancelledEvent)
                    cancelledEvent.recycle()
                }
                cancelActiveDrag()
            }
            if (hasTwoFingerTouch) {
                handleTwist(event)
            } else {
                gestureDetector.onTouchEvent(event)
                dragStartPoint?.let { startPoint -> handleDragTouch(event, startPoint) }
            }
            true
        }
    }

    /** Tracks the angle between two fingers and reports each change as a yaw step. */
    private fun handleTwist(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> if (event.pointerCount == 2) {
                twist.startTwistAtAngleBetweenFingers(fingerAngle(event))
            }
            MotionEvent.ACTION_MOVE -> if (event.pointerCount == 2) {
                val previousYaw = twist.yawRotationAboutVerticalAxisRadians
                twist.continueTwistToAngleBetweenFingers(fingerAngle(event))
                val deltaYaw = twist.yawRotationAboutVerticalAxisRadians - previousYaw
                if (deltaYaw != 0f) onTwist(deltaYaw)
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> twist.endTwist()
        }
    }

    /** The screen angle of the line from the first finger to the second. */
    private fun fingerAngle(event: MotionEvent): Float =
        atan2(event.getY(1) - event.getY(0), event.getX(1) - event.getX(0))

    /** Ends any drag in progress without moving the box. */
    fun cancelActiveDrag() {
        if (dragStartPoint != null) finishDrag(releasePoint = null)
    }

    /** Follows the finger during a drag once it moves beyond the touch slop, and ends the drag on release or cancel. */
    private fun handleDragTouch(event: MotionEvent, startPoint: ScanVolumeScreenPoint) {
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val pointer = screenPointFrom(event)
                val offsetX = pointer.xPixels - startPoint.xPixels
                val offsetY = pointer.yPixels - startPoint.yPixels
                if (offsetX * offsetX + offsetY * offsetY > touchSlopPixels * touchSlopPixels) {
                    hasMovedPastTouchSlop = true
                }
                if (hasMovedPastTouchSlop) onDragMove(pointer)
            }
            MotionEvent.ACTION_UP -> finishDrag(if (hasMovedPastTouchSlop) screenPointFrom(event) else null)
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> cancelActiveDrag()
        }
    }

    /** Ends the drag and reports the release point, or null if the box should stay where it was. */
    private fun finishDrag(releasePoint: ScanVolumeScreenPoint?) {
        dragStartPoint = null
        hasMovedPastTouchSlop = false
        onDragEnd(releasePoint)
    }

    /** The touch position of [event] as a screen point. */
    private fun screenPointFrom(event: MotionEvent) = ScanVolumeScreenPoint(event.x, event.y)
}
