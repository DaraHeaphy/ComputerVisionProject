package com.scantoar.render

import android.opengl.GLES20 as Gl
import android.opengl.Matrix
import com.google.ar.core.Anchor
import com.google.ar.core.TrackingState

/**
 * Draws the scan volume as the 12 edges of a box: cyan while it can still be adjusted, green once
 * locked for scanning. A unit box is uploaded once and stretched to the chosen size every frame.
 * Every function must be called on the GL thread, after [createGlResources], and after
 * [ScannedModelRenderer.drawModel] in the same frame so the model's depth is already there.
 */
class ScanVolumeWireframeRenderer {
    private var shaderProgram = 0
    private var vertexPositionAttribute = 0
    private var modelViewProjectionUniform = 0
    private var lineColourUniform = 0
    private var unitBoxEdgeBufferId = 0
    private val unitBoxEdgeEndpoints = createUnitBoxEdgeEndpoints()

    private val worldFromAnchorMatrix = FloatArray(16)
    private val worldFromStretchedBoxMatrix = FloatArray(16)
    private val viewFromStretchedBoxMatrix = FloatArray(16)
    private val modelViewProjectionMatrix = FloatArray(16)

    /** Call from onSurfaceCreated. */
    fun createGlResources() {
        shaderProgram = GlShaderPrograms.compileAndLinkShaderProgram(VERTEX_SHADER_SOURCE, FRAGMENT_SHADER_SOURCE)
        vertexPositionAttribute = Gl.glGetAttribLocation(shaderProgram, "vertexPosition")
        modelViewProjectionUniform = Gl.glGetUniformLocation(shaderProgram, "modelViewProjection")
        lineColourUniform = Gl.glGetUniformLocation(shaderProgram, "lineColour")

        val bufferIds = IntArray(1)
        Gl.glGenBuffers(1, bufferIds, 0)
        unitBoxEdgeBufferId = bufferIds[0]
        Gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, unitBoxEdgeBufferId)
        Gl.glBufferData(
            Gl.GL_ARRAY_BUFFER,
            unitBoxEdgeEndpoints.size * Float.SIZE_BYTES,
            copyIntoNativeOrderFloatBuffer(unitBoxEdgeEndpoints),
            Gl.GL_STATIC_DRAW,
        )
        Gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, 0)
    }

    /**
     * Takes the values ScanVolumeController exposes (scanVolumeAnchor, scanVolumeSizeMetres, isLockedForScanning).
     * Matrices are 4x4 column-major, as ARCore's camera gives them. Draws nothing while the box is not tracked.
     */
    fun drawScanVolume(
        scanVolumeAnchor: Anchor?,
        scanVolumeSizeMetres: FloatArray,
        isLockedForScanning: Boolean,
        projectionMatrix: FloatArray,
        viewMatrix: FloatArray,
    ) {
        if (scanVolumeAnchor == null || scanVolumeAnchor.trackingState != TrackingState.TRACKING) return
        require(scanVolumeSizeMetres.size == 3) { "scanVolumeSizeMetres must hold width, height and depth" }

        scanVolumeAnchor.pose.toMatrix(worldFromAnchorMatrix, 0)
        Matrix.scaleM(
            worldFromStretchedBoxMatrix, 0, worldFromAnchorMatrix, 0,
            scanVolumeSizeMetres[0], scanVolumeSizeMetres[1], scanVolumeSizeMetres[2],
        )
        Matrix.multiplyMM(viewFromStretchedBoxMatrix, 0, viewMatrix, 0, worldFromStretchedBoxMatrix, 0)
        Matrix.multiplyMM(modelViewProjectionMatrix, 0, projectionMatrix, 0, viewFromStretchedBoxMatrix, 0)
        val lineColour = if (isLockedForScanning) LOCKED_COLOUR_GREEN else ADJUSTABLE_COLOUR_CYAN

        Gl.glUseProgram(shaderProgram)
        Gl.glUniformMatrix4fv(modelViewProjectionUniform, 1, false, modelViewProjectionMatrix, 0)
        Gl.glUniform4fv(lineColourUniform, 1, lineColour, 0)
        Gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, unitBoxEdgeBufferId)
        Gl.glVertexAttribPointer(vertexPositionAttribute, 3, Gl.GL_FLOAT, false, 0, 0)
        Gl.glEnableVertexAttribArray(vertexPositionAttribute)

        // Lines are hidden behind the model but never write depth, so they cannot hide it.
        drawWithDepthTestThenRestorePreviousDepthState(writeDepth = false) {
            Gl.glDrawArrays(Gl.GL_LINES, 0, unitBoxEdgeEndpoints.size / 3)
        }

        Gl.glDisableVertexAttribArray(vertexPositionAttribute)
        Gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, 0)
    }

    /** Box with x and z from -0.5 to 0.5 and y from 0 to 1, as 24 line endpoints of 3 floats each. */
    private fun createUnitBoxEdgeEndpoints(): FloatArray {
        val bottomCorners = listOf(
            floatArrayOf(-0.5f, 0f, -0.5f), floatArrayOf(0.5f, 0f, -0.5f),
            floatArrayOf(0.5f, 0f, 0.5f), floatArrayOf(-0.5f, 0f, 0.5f),
        )
        val topCorners = bottomCorners.map { bottomCorner -> floatArrayOf(bottomCorner[0], 1f, bottomCorner[2]) }

        val edgeEndpoints = ArrayList<Float>()
        for (cornerIndex in 0 until 4) {
            val nextCornerIndex = (cornerIndex + 1) % 4
            edgeEndpoints += bottomCorners[cornerIndex].toList() + bottomCorners[nextCornerIndex].toList()
            edgeEndpoints += topCorners[cornerIndex].toList() + topCorners[nextCornerIndex].toList()
            edgeEndpoints += bottomCorners[cornerIndex].toList() + topCorners[cornerIndex].toList()
        }
        return edgeEndpoints.toFloatArray()
    }

    private companion object {
        val ADJUSTABLE_COLOUR_CYAN = floatArrayOf(0.1f, 0.8f, 1f, 1f)
        val LOCKED_COLOUR_GREEN = floatArrayOf(0.2f, 0.9f, 0.4f, 1f)

        const val VERTEX_SHADER_SOURCE = """
            uniform mat4 modelViewProjection;
            attribute vec3 vertexPosition;

            void main() {
                gl_Position = modelViewProjection * vec4(vertexPosition, 1.0);
            }
        """

        const val FRAGMENT_SHADER_SOURCE = """
            precision mediump float;
            uniform vec4 lineColour;

            void main() {
                gl_FragColor = lineColour;
            }
        """
    }
}
