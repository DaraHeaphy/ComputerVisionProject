package com.scantoar.render

import android.opengl.GLES20 as Gl
import android.opengl.Matrix
import com.scantoar.shared.ScannedModel
import java.nio.ByteBuffer
import java.nio.ByteOrder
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

        val bufferIds = IntArray(2)
        Gl.glGenBuffers(2, bufferIds, 0)
        vertexPositionBufferId = bufferIds[0]
        vertexColourBufferId = bufferIds[1]
        modelCurrentlyOnGpu = null
        vertexCountOnGpu = 0
    }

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
        vertexCountOnGpu = triangleIndices?.size ?: model.vertices.size / 3
    }

    /** All matrices are 4x4 column-major. worldFromModelMatrix = anchor pose x the gesture transform. */
    fun drawModel(
        projectionMatrix: FloatArray, viewMatrix: FloatArray, worldFromModelMatrix: FloatArray,
        pointLimit: Int? = null,
    ) {
        if (vertexCountOnGpu == 0) return
        Matrix.multiplyMM(viewFromModelMatrix, 0, viewMatrix, 0, worldFromModelMatrix, 0)
        Matrix.multiplyMM(modelViewProjectionMatrix, 0, projectionMatrix, 0, viewFromModelMatrix, 0)

        Gl.glUseProgram(shaderProgram)
        Gl.glUniformMatrix4fv(modelViewProjectionUniform, 1, false, modelViewProjectionMatrix, 0)
        Gl.glUniform1f(pointSizeUniform, pointSizePixels)
        Gl.glUniform1i(drawRoundPointsUniform, if (drawingSurfaceMesh) 0 else 1)
        bindFloatBufferToAttribute(vertexPositionBufferId, vertexPositionAttribute, floatsPerVertex = 3)
        bindFloatBufferToAttribute(vertexColourBufferId, vertexColourAttribute, floatsPerVertex = 3)

        drawWithDepthTestThenRestorePreviousDepthState(writeDepth = true) {
            val primitive = if (drawingSurfaceMesh) Gl.GL_TRIANGLES else Gl.GL_POINTS
            val drawCount = if (!drawingSurfaceMesh && pointLimit != null) {
                pointLimit.coerceIn(0, vertexCountOnGpu)
            } else {
                vertexCountOnGpu
            }
            Gl.glDrawArrays(primitive, 0, drawCount)
        }

        Gl.glDisableVertexAttribArray(vertexPositionAttribute)
        Gl.glDisableVertexAttribArray(vertexColourAttribute)
        Gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, 0)
    }

    private fun uploadVertexAttribute(bufferId: Int, components: FloatArray, triangleIndices: IntArray?) {
        val attributeBuffer = if (triangleIndices == null) {
            copyIntoNativeOrderFloatBuffer(components)
        } else {
            expandTriangleAttribute(components, triangleIndices)
        }
        Gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, bufferId)
        Gl.glBufferData(
            Gl.GL_ARRAY_BUFFER,
            attributeBuffer.remaining() * Float.SIZE_BYTES,
            attributeBuffer,
            Gl.GL_STATIC_DRAW,
        )
        Gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, 0)
    }

    private fun expandTriangleAttribute(components: FloatArray, triangleIndices: IntArray): FloatBuffer {
        // Expanding on upload keeps the renderer compatible with GLES 2 devices without 32-bit index support.
        val expanded = ByteBuffer.allocateDirect(triangleIndices.size * 3 * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (vertexIndex in triangleIndices) {
            expanded.put(components, vertexIndex * 3, 3)
        }
        expanded.flip()
        return expanded
    }

    private fun bindFloatBufferToAttribute(bufferId: Int, attributeLocation: Int, floatsPerVertex: Int) {
        Gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, bufferId)
        Gl.glVertexAttribPointer(attributeLocation, floatsPerVertex, Gl.GL_FLOAT, false, 0, 0)
        Gl.glEnableVertexAttribArray(attributeLocation)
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
