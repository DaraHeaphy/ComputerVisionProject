package com.scantoar.render

import android.opengl.Matrix
import com.google.ar.core.examples.java.common.samplerender.Framebuffer
import com.google.ar.core.examples.java.common.samplerender.Mesh
import com.google.ar.core.examples.java.common.samplerender.SampleRender
import com.google.ar.core.examples.java.common.samplerender.Shader
import com.google.ar.core.examples.java.common.samplerender.VertexBuffer
import com.scantoar.shared.ScannedModel

/**
 * N3: draws a ScannedModel as coloured points, reusing the hello_ar sample's
 * samplerender classes (Shader, Mesh, VertexBuffer) instead of a 3D engine.
 *
 * "Depth testing" is switched on, so a point behind another point is hidden, as in
 * real life. Without it, points would simply be painted in the order they are drawn.
 *
 * Create it in onSurfaceCreated and call every method on the GL thread (OpenGL only
 * works on the thread that owns its context).
 *
 * Vertices are in metres in the object-local frame, so with no gesture scaling the
 * model appears at its true size relative to the anchor.

 * HOW A 3D POINT REACHES THE SCREEN (the "MVP" matrix)
 * Each vertex goes through a chain of 4x4 matrices, applied right to left:
 *
 *   clip = projection * view * worldFromModel * vertex
 *
 *   worldFromModel  model metres -> AR world metres (anchor pose, times the gesture matrix)
 *   view            world -> camera (where the phone is and which way it points; from ARCore)
 *   projection      camera -> screen, with perspective (far things smaller; from ARCore)
 *
 * We multiply the three matrices once per frame on the CPU and send the product to the
 * GPU as u_ModelViewProjection, instead of doing three multiplications per vertex.
 */
class ModelPointRenderer(render: SampleRender) {
    private val shader: Shader = Shader.createFromAssets(
        render, "shaders/model_points.vert", "shaders/model_points.frag", null,
    ).setDepthTest(true).setDepthWrite(true)

    // Two GPU-side arrays, 3 floats per vertex each: positions (x, y, z) and colours (r, g, b).
    // Their order in the Mesh decides the attribute location in the shader: 0 = position, 1 = colour.
    private val positions = VertexBuffer(render, 3, null)
    private val colors = VertexBuffer(render, 3, null)
    // POINTS: draw every vertex as a dot. null = no index buffer, since points need no triangles.
    private val mesh = Mesh(render, Mesh.PrimitiveMode.POINTS, null, arrayOf(positions, colors))

    private var uploaded: ScannedModel? = null
    // Scratch matrices, allocated once and reused every frame (allocating in draw() 60 times
    // a second would keep the garbage collector busy and cause stutters).
    private val mvp = FloatArray(16)
    private val viewModel = FloatArray(16)

    /** Point size in screen pixels; adjustable from the UI (acceptance: "point size adjustable"). */
    var pointSizePx: Float = 8f
        set(value) { field = value.coerceIn(1f, 64f) }

    /**
     * Uploads the model to the GPU, but only when it is a different object from last time.
     * Copying ~100k points to the GPU is slow, so it must not happen on every frame.
     * `===` compares identity (is it the very same object?), not contents.
     */
    fun setModel(model: ScannedModel?) {
        if (model === uploaded) return
        uploaded = model
        if (model != null) {
            positions.set(directFloats(model.vertices))
            colors.set(directFloats(model.colors))
        }
    }

    /**
     * @param worldFromModel anchor matrix x local gesture matrix (column-major 4x4).
     * @param framebuffer the sample's virtual-scene framebuffer, or null for the default one.
     */
    fun draw(
        render: SampleRender,
        projection: FloatArray,
        view: FloatArray,
        worldFromModel: FloatArray,
        framebuffer: Framebuffer?,
    ) {
        if (uploaded == null) return
        // mvp = projection * (view * worldFromModel); see the class comment.
        Matrix.multiplyMM(viewModel, 0, view, 0, worldFromModel, 0)
        Matrix.multiplyMM(mvp, 0, projection, 0, viewModel, 0)
        shader.setMat4("u_ModelViewProjection", mvp)
        shader.setFloat("u_PointSize", pointSizePx)
        render.draw(mesh, shader, framebuffer)
    }

    companion object {
        /** A 0.2 m coloured cube of points, for testing before a real model exists (Day 1 gate). */
        fun syntheticCube(pointsPerEdge: Int = 21, sizeMetres: Float = 0.2f): ScannedModel {
            val vertices = ArrayList<Float>()
            val colors = ArrayList<Float>()
            val last = pointsPerEdge - 1
            val step = sizeMetres / last // gap between neighbouring points
            // Walk a 3D grid of i, j, k and keep only the points on the cube's six faces.
            for (i in 0..last) {
                for (j in 0..last) {
                    for (k in 0..last) {
                        val onSurface = i == 0 || j == 0 || k == 0 || i == last || j == last || k == last
                        if (!onSurface) continue
                        // Object-local frame: x and z centred on 0, y from 0 (bottom) upwards.
                        vertices += listOf(i * step - sizeMetres / 2, j * step, k * step - sizeMetres / 2)
                        // Colour by position (red along x, green along y, blue along z) so the
                        // orientation is easy to see: e.g. the top is greener than the bottom.
                        colors += listOf(i / last.toFloat(), j / last.toFloat(), k / last.toFloat())
                    }
                }
            }
            return ScannedModel(vertices.toFloatArray(), colors.toFloatArray())
        }
    }
}
