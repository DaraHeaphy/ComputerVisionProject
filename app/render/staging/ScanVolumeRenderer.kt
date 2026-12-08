package com.scantoar.render

import android.opengl.Matrix
import com.google.ar.core.TrackingState
import com.google.ar.core.examples.java.common.samplerender.Framebuffer
import com.google.ar.core.examples.java.common.samplerender.Mesh
import com.google.ar.core.examples.java.common.samplerender.SampleRender
import com.google.ar.core.examples.java.common.samplerender.Shader
import com.google.ar.core.examples.java.common.samplerender.VertexBuffer

/**
 * N4: draws the scan volume as a wireframe box in the camera view. GL thread only.
 *
 * Trick: we upload ONE box of size 1 x 1 x 1 to the GPU, once. Each frame we stretch it
 * to the user's chosen size with a scale matrix, so changing the sliders never needs a
 * new upload. The final transform is the usual MVP (see ModelPointRenderer):
 *
 *   mvp = projection * view * anchor * scale(sizeX, sizeY, sizeZ)
 *
 * Depth TEST is on, so parts of the box behind a virtual object are hidden,
 * but depth WRITE is off, so the thin lines never hide the model drawn after them.
 */
class ScanVolumeRenderer(render: SampleRender) {
    private val shader: Shader = Shader.createFromAssets(
        render, "shaders/wire_box.vert", "shaders/wire_box.frag", null,
    ).setDepthTest(true).setDepthWrite(false)

    private val mesh = Mesh(
        render, Mesh.PrimitiveMode.LINES, null,
        arrayOf(VertexBuffer(render, 3, directFloats(unitBoxEdges()))), // LINES: every 2 vertices make one line
    )
    private val anchorMatrix = FloatArray(16)
    private val model = FloatArray(16)
    private val viewModel = FloatArray(16)
    private val mvp = FloatArray(16)

    /** Colours: cyan while adjusting, green while locked for scanning. */
    fun draw(
        render: SampleRender,
        controller: ScanVolumeController,
        projection: FloatArray,
        view: FloatArray,
        framebuffer: Framebuffer?,
    ) {
        val anchor = controller.anchor ?: return
        if (anchor.trackingState != TrackingState.TRACKING) return
        val s = controller.sizeMetres
        anchor.pose.toMatrix(anchorMatrix, 0)
        // model = anchor * scale. This form of scaleM writes the scaled copy of anchorMatrix into model.
        Matrix.scaleM(model, 0, anchorMatrix, 0, s[0], s[1], s[2])
        Matrix.multiplyMM(viewModel, 0, view, 0, model, 0)
        Matrix.multiplyMM(mvp, 0, projection, 0, viewModel, 0)
        val colour = if (controller.locked) floatArrayOf(0.2f, 0.9f, 0.4f, 1f) else floatArrayOf(0.1f, 0.8f, 1f, 1f)
        shader.setMat4("u_ModelViewProjection", mvp).setVec4("u_Color", colour)
        render.draw(mesh, shader, framebuffer)
    }

    /**
     * The 12 edges of a unit box with x and z from -0.5 to 0.5 and y from 0 to 1
     * (bottom centre at the origin, matching the scan volume's frame).
     * Returned as 24 points (2 per edge), 3 floats each.
     */
    private fun unitBoxEdges(): FloatArray {
        // Corners 0-3 are the bottom square, 4-7 the top square directly above them.
        val corners = arrayOf(
            floatArrayOf(-0.5f, 0f, -0.5f), floatArrayOf(0.5f, 0f, -0.5f),
            floatArrayOf(0.5f, 0f, 0.5f), floatArrayOf(-0.5f, 0f, 0.5f),
            floatArrayOf(-0.5f, 1f, -0.5f), floatArrayOf(0.5f, 1f, -0.5f),
            floatArrayOf(0.5f, 1f, 0.5f), floatArrayOf(-0.5f, 1f, 0.5f),
        )
        val edges = listOf(
            0 to 1, 1 to 2, 2 to 3, 3 to 0, // bottom square
            4 to 5, 5 to 6, 6 to 7, 7 to 4, // top square
            0 to 4, 1 to 5, 2 to 6, 3 to 7, // vertical posts
        )
        val points = ArrayList<Float>()
        for ((from, to) in edges) {
            points += corners[from].toList()
            points += corners[to].toList()
        }
        return points.toFloatArray()
    }
}
