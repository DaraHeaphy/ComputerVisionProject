package com.scantoar.session

import android.opengl.GLES20
import android.opengl.Matrix
import com.google.ar.core.Camera
import com.google.ar.core.Pose
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class ScanVolumeWireframeRenderer {
    private val unitBoxVertices = ByteBuffer.allocateDirect(UNIT_BOX_VERTICES.size * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply { put(UNIT_BOX_VERTICES).rewind() }
    private val boxEdgeIndices = ByteBuffer.allocateDirect(BOX_EDGE_INDICES.size)
        .apply { put(BOX_EDGE_INDICES).rewind() }
    private val worldFromUnitBox = FloatArray(16)
    private val viewFromWorld = FloatArray(16)
    private val clipFromView = FloatArray(16)
    private val viewFromUnitBox = FloatArray(16)
    private val clipFromUnitBox = FloatArray(16)

    private var wireframeProgramId = 0
    private var unitBoxPositionAttributeLocation = 0
    private var clipFromUnitBoxUniformLocation = 0

    fun initialize() {
        wireframeProgramId = linkGlShaderProgram(VERTEX_SHADER_SOURCE, FRAGMENT_SHADER_SOURCE)
        unitBoxPositionAttributeLocation = GLES20.glGetAttribLocation(wireframeProgramId, "unitBoxPosition")
        clipFromUnitBoxUniformLocation = GLES20.glGetUniformLocation(wireframeProgramId, "clipFromUnitBox")
    }

    fun draw(arCoreCamera: Camera, worldFromObjectPose: Pose) {
        updateClipFromUnitBoxMatrix(arCoreCamera, worldFromObjectPose)

        GLES20.glUseProgram(wireframeProgramId)
        GLES20.glUniformMatrix4fv(clipFromUnitBoxUniformLocation, 1, false, clipFromUnitBox, 0)
        GLES20.glVertexAttribPointer(unitBoxPositionAttributeLocation, 3, GLES20.GL_FLOAT, false, 0, unitBoxVertices)
        GLES20.glEnableVertexAttribArray(unitBoxPositionAttributeLocation)
        GLES20.glLineWidth(3f)
        GLES20.glDrawElements(GLES20.GL_LINES, BOX_EDGE_INDICES.size, GLES20.GL_UNSIGNED_BYTE, boxEdgeIndices)
        GLES20.glLineWidth(1f)
        GLES20.glDisableVertexAttribArray(unitBoxPositionAttributeLocation)
    }

    private fun updateClipFromUnitBoxMatrix(arCoreCamera: Camera, worldFromObjectPose: Pose) {
        worldFromObjectPose.toMatrix(worldFromUnitBox, 0)
        val scanVolumeEdgeMetres = DEFAULT_SCAN_VOLUME_EDGE_METRES
        Matrix.scaleM(worldFromUnitBox, 0, scanVolumeEdgeMetres, scanVolumeEdgeMetres, scanVolumeEdgeMetres)
        arCoreCamera.getViewMatrix(viewFromWorld, 0)
        arCoreCamera.getProjectionMatrix(clipFromView, 0, NEAR_CLIP_METRES, FAR_CLIP_METRES)
        Matrix.multiplyMM(viewFromUnitBox, 0, viewFromWorld, 0, worldFromUnitBox, 0)
        Matrix.multiplyMM(clipFromUnitBox, 0, clipFromView, 0, viewFromUnitBox, 0)
    }

    private companion object {
        const val NEAR_CLIP_METRES = 0.02f
        const val FAR_CLIP_METRES = 20f

        val UNIT_BOX_VERTICES = floatArrayOf(
            -0.5f, 0f, -0.5f,
            0.5f, 0f, -0.5f,
            0.5f, 0f, 0.5f,
            -0.5f, 0f, 0.5f,
            -0.5f, 1f, -0.5f,
            0.5f, 1f, -0.5f,
            0.5f, 1f, 0.5f,
            -0.5f, 1f, 0.5f,
        )
        val BOX_EDGE_INDICES = byteArrayOf(
            0, 1, 1, 2, 2, 3, 3, 0,
            4, 5, 5, 6, 6, 7, 7, 4,
            0, 4, 1, 5, 2, 6, 3, 7,
        )

        const val VERTEX_SHADER_SOURCE = """
            attribute vec3 unitBoxPosition;
            uniform mat4 clipFromUnitBox;

            void main() {
                gl_Position = clipFromUnitBox * vec4(unitBoxPosition, 1.0);
            }
        """

        const val FRAGMENT_SHADER_SOURCE = """
            precision mediump float;

            void main() {
                gl_FragColor = vec4(0.16, 0.95, 0.85, 1.0);
            }
        """
    }
}
