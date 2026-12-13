package com.scantoar.render

import android.opengl.GLES20 as Gl
import com.scantoar.shared.ScannedModel
import java.nio.FloatBuffer

/**
 * Draws a [ScannedModel] as coloured triangles or round points with depth testing.
 * Every function must be called on the GL thread, after [createGlResources].
 * Draw the model before [ScanVolumeWireframeRenderer] so the box edges behind the model are hidden.
 */
class ScannedModelRenderer {
    private var shaderProgram = 0
    private var vertexPositionAttribute = 0
    private var vertexColourAttribute = 0
    private var modelViewProjectionUniform = 0
    private var pointSizeUniform = 0
    private var drawRoundPointsUniform = 0
    private var vertexPositionBufferId = 0
    private var vertexColourBufferId = 0

    private var modelCurrentlyOnGpu: ScannedModel? = null
    private var vertexCountOnGpu = 0
    private var drawingSurfaceMesh = false

    private val viewFromModelMatrix = FloatArray(16)
    private val modelViewProjectionMatrix = FloatArray(16)

    /** On-screen diameter of each point, clamped to the supported range. */
    var pointSizePixels: Float = DEFAULT_POINT_SIZE_PIXELS
        set(requestedPointSizePixels) {
            field = requestedPointSizePixels.coerceIn(MINIMUM_POINT_SIZE_PIXELS, MAXIMUM_POINT_SIZE_PIXELS)
        }

    /** Call from onSurfaceCreated. A new GL surface loses all GPU buffers, so the model is uploaded again. */
    fun createGlResources() {
        shaderProgram = GlShaderPrograms.compileAndLinkShaderProgram(VERTEX_SHADER_SOURCE, FRAGMENT_SHADER_SOURCE)
        vertexPositionAttribute = Gl.glGetAttribLocation(shaderProgram, "vertexPosition")
        vertexColourAttribute = Gl.glGetAttribLocation(shaderProgram, "vertexColour")
        modelViewProjectionUniform = Gl.glGetUniformLocation(shaderProgram, "modelViewProjection")
        pointSizeUniform = Gl.glGetUniformLocation(shaderProgram, "pointSizePixels")
        drawRoundPointsUniform = Gl.glGetUniformLocation(shaderProgram, "drawRoundPoints")

        val bufferIds = generateGlBufferIds(2)
        vertexPositionBufferId = bufferIds[0]
        vertexColourBufferId = bufferIds[1]
        modelCurrentlyOnGpu = null
        vertexCountOnGpu = 0
    }

    /**
     * Uploads [model] to the GPU unless the same model is already there in the same display mode.
     *
     * @param model the model to draw, or null to draw nothing.
     * @param showSurfaceMesh draw triangles when the model has them; otherwise draw points.
     */
    fun uploadModelIfChanged(model: ScannedModel?, showSurfaceMesh: Boolean) {
        val triangleIndices = model?.indices?.takeIf { showSurfaceMesh && it.isNotEmpty() }
        val shouldDrawSurfaceMesh = triangleIndices != null
        if (model === modelCurrentlyOnGpu && drawingSurfaceMesh == shouldDrawSurfaceMesh) return
        modelCurrentlyOnGpu = model
        drawingSurfaceMesh = shouldDrawSurfaceMesh
        if (model == null) {
            vertexCountOnGpu = 0
            return
        }
        require(model.vertices.size % 3 == 0) { "Vertices must be xyz triples" }
        require(model.colors.size == model.vertices.size) { "Colours must have one rgb triple per vertex" }
        uploadVertexAttribute(vertexPositionBufferId, model.vertices, triangleIndices)
        uploadVertexAttribute(vertexColourBufferId, model.colors, triangleIndices)
        vertexCountOnGpu = triangleIndices?.size ?: (model.vertices.size / 3)
    }

    /** All matrices are 4x4 column-major. worldFromModelMatrix = anchor pose x the gesture transform. */
    fun drawModel(
        projectionMatrix: FloatArray, viewMatrix: FloatArray, worldFromModelMatrix: FloatArray,
        pointLimit: Int? = null,
    ) {
        if (vertexCountOnGpu == 0) return
        writeModelViewProjectionMatrix(
            modelViewProjectionMatrix, projectionMatrix, viewMatrix, worldFromModelMatrix, viewFromModelMatrix,
        )

        Gl.glUseProgram(shaderProgram)
        Gl.glUniformMatrix4fv(modelViewProjectionUniform, 1, false, modelViewProjectionMatrix, 0)
        Gl.glUniform1f(pointSizeUniform, pointSizePixels)
        Gl.glUniform1i(drawRoundPointsUniform, if (drawingSurfaceMesh) 0 else 1)
        bindGlArrayBufferToVertexAttribute(vertexPositionBufferId, vertexPositionAttribute, floatsPerVertex = 3)
        bindGlArrayBufferToVertexAttribute(vertexColourBufferId, vertexColourAttribute, floatsPerVertex = 3)

        val primitive = if (drawingSurfaceMesh) Gl.GL_TRIANGLES else Gl.GL_POINTS
        val drawCount = if (drawingSurfaceMesh || pointLimit == null) vertexCountOnGpu
        else pointLimit.coerceIn(0, vertexCountOnGpu)
        drawWithDepthTestThenRestorePreviousDepthState(writeDepth = true) {
            Gl.glDrawArrays(primitive, 0, drawCount)
        }

        Gl.glDisableVertexAttribArray(vertexPositionAttribute)
        Gl.glDisableVertexAttribArray(vertexColourAttribute)
        Gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, 0)
    }

    /** Uploads one per-vertex attribute (positions or colours), expanded per triangle corner when drawing a mesh. */
    private fun uploadVertexAttribute(bufferId: Int, components: FloatArray, triangleIndices: IntArray?) {
        val attributeBuffer = if (triangleIndices == null) {
            copyIntoNativeOrderFloatBuffer(components)
        } else {
            expandTriangleAttribute(components, triangleIndices)
        }
        uploadFloatsToGlArrayBuffer(bufferId, attributeBuffer)
    }

    /**
     * Repeats each vertex's 3 components once per triangle corner, so triangles can be drawn without an index buffer.
     * Expanding on upload keeps the renderer compatible with GLES 2 devices without 32-bit index support.
     */
    private fun expandTriangleAttribute(components: FloatArray, triangleIndices: IntArray): FloatBuffer {
        val expanded = allocateNativeOrderFloatBuffer(triangleIndices.size * 3)
        for (vertexIndex in triangleIndices) {
            expanded.put(components, vertexIndex * 3, 3)
        }
        expanded.flip()
        return expanded
    }

    companion object {
        const val DEFAULT_POINT_SIZE_PIXELS = 8f
        const val MINIMUM_POINT_SIZE_PIXELS = 1f
        const val MAXIMUM_POINT_SIZE_PIXELS = 64f

        private const val VERTEX_SHADER_SOURCE = """
            uniform mat4 modelViewProjection;
            uniform float pointSizePixels;
            attribute vec3 vertexPosition;
            attribute vec3 vertexColour;
            varying lowp vec3 pointColour;

            void main() {
                gl_Position = modelViewProjection * vec4(vertexPosition, 1.0);
                gl_PointSize = pointSizePixels;
                pointColour = vertexColour;
            }
        """

        // gl_PointCoord spans the point's square from 0 to 1; discarding outside radius 0.5 makes points round.
        private const val FRAGMENT_SHADER_SOURCE = """
            precision mediump float;
            varying lowp vec3 pointColour;
            uniform bool drawRoundPoints;

            void main() {
                if (drawRoundPoints) {
                    vec2 offsetFromPointCentre = gl_PointCoord - vec2(0.5);
                    if (dot(offsetFromPointCentre, offsetFromPointCentre) > 0.25) {
                        discard;
                    }
                }
                gl_FragColor = vec4(pointColour, 1.0);
            }
        """
    }
}
