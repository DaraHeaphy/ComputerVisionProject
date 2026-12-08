package com.scantoar.render

import android.content.Context
import android.opengl.Matrix
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/**
 * N6: two-finger gestures on the placed model.
 *  - Twist (rotate two fingers): turns the model about its vertical axis.
 *  - Pinch (fingers apart/together): scales the model.
 * Single-finger taps are NOT handled here; they are left for placement (YOURNAME's Y4).
 *
 * The gestures only change the model's LOCAL matrix. The ARCore anchor that pins the
 * model to the floor is never touched, so twisting or pinching cannot make it drift.
 *
 * THREADS
 * Android delivers touches on the UI thread, but the renderer reads [localModelMatrix]
 * on the GL thread. `@Volatile` makes sure a value written by one thread is seen at
 * once by the other (without it, the GL thread could keep using a stale cached copy).
 */
class ModelGestures(context: Context) {
    @Volatile var yawRadians = 0f
        private set
    @Volatile var scale = 1f
        private set

    /** True when the model is shown at its real, measured size (show a hint in the UI otherwise). */
    val isTrueSize: Boolean get() = scale == 1f

    /** Angle of the line between the two fingers at the previous touch event; null if no twist is in progress. */
    private var lastTwistAngle: Float? = null

    // Android's built-in pinch detector. It reports scaleFactor = (finger distance now) / (finger distance before).
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            var newScale = (scale * detector.scaleFactor).coerceIn(MIN_SCALE, MAX_SCALE)
            // Snap to exactly 1 when close, so the user can easily get back to true size.
            if (abs(newScale - 1f) < SNAP_TO_TRUE_SIZE) newScale = 1f
            scale = newScale
            return true
        }
    })

    /**
     * Call from the view's touch listener with every touch event.
     * Returns true when this was a two-finger gesture, so the caller should NOT treat it as a tap.
     */
    fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        if (event.pointerCount < 2) {
            lastTwistAngle = null
            return false
        }
        when (event.actionMasked) {
            // Second finger touched down: remember the starting angle.
            MotionEvent.ACTION_POINTER_DOWN -> lastTwistAngle = twistAngle(event)

            // Fingers moved: turn the model by however much the angle changed.
            MotionEvent.ACTION_MOVE -> {
                val now = twistAngle(event)
                val before = lastTwistAngle
                if (before != null) {
                    var delta = now - before
                    // atan2 jumps from +180° to -180° when the line crosses that direction.
                    // A real twist between two touch events is tiny, so a jump of more than
                    // half a turn must be that wrap-around: undo it by adding/removing a full turn.
                    if (delta > PI) delta -= (2 * PI).toFloat()
                    if (delta < -PI) delta += (2 * PI).toFloat()
                    // Screen y points DOWN, so a clockwise twist on screen gives a positive delta.
                    // Seen from above, the model must also turn clockwise, which is a negative yaw.
                    yawRadians -= delta
                }
                lastTwistAngle = now
            }

            // A finger lifted: the twist is over.
            MotionEvent.ACTION_POINTER_UP -> lastTwistAngle = null
        }
        return true
    }

    fun reset() {
        yawRadians = 0f
        scale = 1f
    }

    /**
     * Writes the model's local transform into [out] (a 4x4 matrix, column-major as OpenGL wants).
     *
     * The result is Ry(yaw) * S(scale): each point is scaled first, then turned. (Matrices
     * apply right to left. With uniform scaling the order does not actually matter, but
     * this is the usual convention.) The renderer then uses worldFromModel = anchor * this.
     * Android's Matrix.rotateM and scaleM multiply onto the RIGHT of what is in [out],
     * so calling rotate then scale produces exactly Ry * S.
     */
    fun localModelMatrix(out: FloatArray) {
        Matrix.setIdentityM(out, 0)
        Matrix.rotateM(out, 0, Math.toDegrees(yawRadians.toDouble()).toFloat(), 0f, 1f, 0f) // about the Y (up) axis, in degrees
        Matrix.scaleM(out, 0, scale, scale, scale)
    }

    /** Angle (radians) of the line from finger 0 to finger 1, measured from the screen's x axis. */
    private fun twistAngle(e: MotionEvent): Float {
        val dx = e.getX(1) - e.getX(0)
        val dy = e.getY(1) - e.getY(0)
        return atan2(dy, dx) // atan2 handles all four quadrants, unlike atan(dy / dx)
    }

    companion object {
        const val MIN_SCALE = 0.25f
        const val MAX_SCALE = 4f
        const val SNAP_TO_TRUE_SIZE = 0.05f
    }
}
