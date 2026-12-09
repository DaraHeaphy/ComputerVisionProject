package com.scantoar.render

import android.opengl.GLES20 as Gl
import android.opengl.Matrix
import com.scantoar.shared.ScannedModel

/**
 * Draws a [ScannedModel] as round coloured points, hidden correctly behind each other.
 * Every function must be called on the GL thread, after [createGlResources].
 * Draw the model before [ScanVolumeWireframeRenderer] so the box edges behind the model are hidden.
 */
class ModelPointRenderer {
    private var shaderProgram = 0
    private var vertexPositionAttribute = 0
    private var vertexColourAttribute = 0
    private var modelViewProjectionUniform = 0
    private var pointSizeUniform = 0
    private var vertexPositionBufferId = 0
    private var vertexColourBufferId = 0

    private var modelCurrentlyOnGpu: ScannedModel? = null
    private var pointCountOnGpu = 0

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

        val bufferIds = IntArray(2)
        Gl.glGenBuffers(2, bufferIds, 0)
        vertexPositionBufferId = bufferIds[0]
        vertexColourBufferId = bufferIds[1]
        modelCurrentlyOnGpu = null
        pointCountOnGpu = 0
    }

    /**
     * Copies the model to the GPU only when it is a different model object from the one already there.
     * Triangle indices are ignored: every vertex is drawn as a point.
     */
    fun uploadModelIfChanged(model: ScannedModel?) {
        if (model === modelCurrentlyOnGpu) return
        if (model != null) {
            require(model.vertices.size % 3 == 0) { "Vertices must be xyz triples" }
            require(model.colors.size == model.vertices.size) { "Colours must have one rgb triple per vertex" }
        }
        modelCurrentlyOnGpu = model
        if (model == null) {
            pointCountOnGpu = 0
            return
        }
        uploadFloatsToGpuBuffer(vertexPositionBufferId, model.vertices)
        uploadFloatsToGpuBuffer(vertexColourBufferId, model.colors)
        pointCountOnGpu = model.vertices.size / 3
    }

    /** All matrices are 4x4 column-major. worldFromModelMatrix = anchor pose x the gesture transform. */
    fun drawModel(projectionMatrix: FloatArray, viewMatrix: FloatArray, worldFromModelMatrix: FloatArray) {
        if (pointCountOnGpu == 0) return
        Matrix.multiplyMM(viewFromModelMatrix, 0, viewMatrix, 0, worldFromModelMatrix, 0)
        Matrix.multiplyMM(modelViewProjectionMatrix, 0, projectionMatrix, 0, viewFromModelMatrix, 0)

        Gl.glUseProgram(shaderProgram)
        Gl.glUniformMatrix4fv(modelViewProjectionUniform, 1, false, modelViewProjectionMatrix, 0)
        Gl.glUniform1f(pointSizeUniform, pointSizePixels)
        bindFloatBufferToAttribute(vertexPositionBufferId, vertexPositionAttribute, floatsPerVertex = 3)
        bindFloatBufferToAttribute(vertexColourBufferId, vertexColourAttribute, floatsPerVertex = 3)

        drawWithDepthTestThenRestorePreviousDepthState(writeDepth = true) {
            Gl.glDrawArrays(Gl.GL_POINTS, 0, pointCountOnGpu)
        }

        Gl.glDisableVertexAttribArray(vertexPositionAttribute)
        Gl.glDisableVertexAttribArray(vertexColourAttribute)
        Gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, 0)
    }

    private fun uploadFloatsToGpuBuffer(bufferId: Int, floatValues: FloatArray) {
        Gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, bufferId)
        Gl.glBufferData(
            Gl.GL_ARRAY_BUFFER,
            floatValues.size * Float.SIZE_BYTES,
            copyIntoNativeOrderFloatBuffer(floatValues),
            Gl.GL_STATIC_DRAW,
        )
        Gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, 0)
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

            void main() {
                vec2 offsetFromPointCentre = gl_PointCoord - vec2(0.5);
                if (dot(offsetFromPointCentre, offsetFromPointCentre) > 0.25) {
                    discard;
                }
                gl_FragColor = vec4(pointColour, 1.0);
            }
        """
    }
}
