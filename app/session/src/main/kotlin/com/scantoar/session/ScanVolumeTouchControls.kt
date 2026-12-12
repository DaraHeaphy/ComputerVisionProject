package com.scantoar.session

import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.scantoar.render.TwistAndPinchAccumulator
import kotlin.math.atan2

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

    private fun fingerAngle(event: MotionEvent): Float =
        atan2(event.getY(1) - event.getY(0), event.getX(1) - event.getX(0))

    fun cancelActiveDrag() {
        if (dragStartPoint != null) finishDrag(releasePoint = null)
    }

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

    private fun finishDrag(releasePoint: ScanVolumeScreenPoint?) {
        dragStartPoint = null
        hasMovedPastTouchSlop = false
        onDragEnd(releasePoint)
    }

    private fun screenPointFrom(event: MotionEvent) = ScanVolumeScreenPoint(event.x, event.y)
}
