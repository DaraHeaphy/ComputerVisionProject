package com.scantoar.session

import android.opengl.Matrix
import com.scantoar.render.ScannedModelRenderer
import com.scantoar.shared.ScannedModel
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** An orbit camera that frames a reconstructed model on a plain background, for reviewing it away from the AR scene. */
internal class ScanReviewPreview {
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val modelTransform = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private var framedModel: ScannedModel? = null
    private val center = FloatArray(3)
    private var radius = 0.1f
    private var yaw = 0.73f
    private var pitch = 0.41f

    /** Turns the view by a drag given as fractions of the viewport width; pitch is limited so the view never flips. */
    fun orbit(horizontalFraction: Float, verticalFraction: Float) {
        yaw += horizontalFraction * 4f
        pitch = (pitch + verticalFraction * 4f).coerceIn(-1.3f, 1.3f)
    }

    /** Frames the model when it changes, sets a perspective projection that fits its bounding sphere and draws it. */
    fun draw(display: ScanReviewDisplay, renderer: ScannedModelRenderer, width: Int, height: Int) {
        if (display.model !== framedModel) frameModel(display.model)
        val aspectRatio = width.toFloat() / height
        val halfVerticalFov = Math.toRadians(20.0)
        val limitingHalfFov = minOf(halfVerticalFov, atan(tan(halfVerticalFov) * aspectRatio))
        val viewingDistance = radius * 1.4f / sin(limitingHalfFov).toFloat()
        Matrix.perspectiveM(projection, 0, 40f, aspectRatio, radius * 0.05f, viewingDistance + radius * 3f)
        // The review sheet covers the bottom of the viewport.
        projection[9] = -0.22f
        Matrix.setLookAtM(
            view, 0,
            center[0] + viewingDistance * cos(pitch) * sin(yaw), center[1] + viewingDistance * sin(pitch),
            center[2] + viewingDistance * cos(pitch) * cos(yaw),
            center[0], center[1], center[2], 0f, 1f, 0f,
        )
        renderer.uploadModelIfChanged(display.model, display.drawSurface)
        renderer.drawModel(projection, view, modelTransform, display.pointLimit)
    }

    /** Centres the camera on the model's bounding box and sizes the view to its bounding sphere. */
    private fun frameModel(model: ScannedModel) {
        framedModel = model
        yaw = 0.73f
        pitch = 0.41f
        val minimum = FloatArray(3) { Float.POSITIVE_INFINITY }
        val maximum = FloatArray(3) { Float.NEGATIVE_INFINITY }
        for (index in model.vertices.indices) {
            val axis = index % 3
            val coordinate = model.vertices[index]
            minimum[axis] = minOf(minimum[axis], coordinate)
            maximum[axis] = maxOf(maximum[axis], coordinate)
        }
        var diameterSquared = 0f
        for (axis in center.indices) {
            center[axis] = (minimum[axis] + maximum[axis]) * 0.5f
            val extent = maximum[axis] - minimum[axis]
            diameterSquared += extent * extent
        }
        radius = (sqrt(diameterSquared) * 0.5f).coerceAtLeast(0.01f)
    }
}
