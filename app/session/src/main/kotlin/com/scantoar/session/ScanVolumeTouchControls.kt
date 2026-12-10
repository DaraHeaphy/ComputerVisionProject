package com.scantoar.session

import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration

internal class ScanVolumeTouchControls(
    cameraPreview: View,
    onTap: (ScanVolumeScreenPoint) -> Unit,
    onHold: (ScanVolumeScreenPoint) -> Boolean,
    private val onDragMove: (ScanVolumeScreenPoint) -> Unit,
    private val onDragEnd: (releasePoint: ScanVolumeScreenPoint?) -> Unit,
) {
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
        },
    )

    init {
        cameraPreview.setOnTouchListener { _, event ->
            gestureDetector.onTouchEvent(event)
            dragStartPoint?.let { startPoint -> handleDragTouch(event, startPoint) }
            true
        }
    }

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
