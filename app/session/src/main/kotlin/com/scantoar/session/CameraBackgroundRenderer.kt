package com.scantoar.session

import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES20
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class CameraBackgroundRenderer {
    private val fullScreenQuadClipSpaceCoordinates = ByteBuffer.allocateDirect(QUAD_COORDINATE_BUFFER_SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            rewind()
        }
    private val cameraImageTextureUvCoordinates = ByteBuffer.allocateDirect(QUAD_COORDINATE_BUFFER_SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    private var cameraBackgroundProgramId = 0
    private var clipSpacePositionAttributeLocation = 0
    private var cameraTextureUvAttributeLocation = 0
    private var cameraImageSamplerUniformLocation = 0
    private var hasTransformedCameraTextureCoordinates = false

    var cameraTextureId = 0
        private set

    fun initialize() {
        cameraTextureId = createExternalCameraTexture()
        cameraBackgroundProgramId = linkCameraBackgroundProgram()
        clipSpacePositionAttributeLocation = GLES20.glGetAttribLocation(cameraBackgroundProgramId, "clipSpacePosition")
        cameraTextureUvAttributeLocation = GLES20.glGetAttribLocation(cameraBackgroundProgramId, "cameraTextureUv")
        cameraImageSamplerUniformLocation = GLES20.glGetUniformLocation(cameraBackgroundProgramId, "cameraImageSampler")
        hasTransformedCameraTextureCoordinates = false
    }

    fun draw(arCoreFrame: Frame) {
        ensureCameraTextureCoordinatesMatchDisplayGeometry(arCoreFrame)
        drawCameraTextureAcrossViewport()
    }

    private fun createExternalCameraTexture(): Int {
        val generatedExternalTextureIds = IntArray(1)
        GLES20.glGenTextures(1, generatedExternalTextureIds, 0)
        val externalCameraTextureId = generatedExternalTextureIds.single()
        GLES20.glBindTexture(GL_TEXTURE_EXTERNAL_OES, externalCameraTextureId)
        GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return externalCameraTextureId
    }

    private fun ensureCameraTextureCoordinatesMatchDisplayGeometry(arCoreFrame: Frame) {
        if (hasTransformedCameraTextureCoordinates && !arCoreFrame.hasDisplayGeometryChanged()) return

        fullScreenQuadClipSpaceCoordinates.rewind()
        cameraImageTextureUvCoordinates.rewind()
        arCoreFrame.transformCoordinates2d(
            Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,
            fullScreenQuadClipSpaceCoordinates,
            Coordinates2d.TEXTURE_NORMALIZED,
            cameraImageTextureUvCoordinates,
        )
        hasTransformedCameraTextureCoordinates = true
    }

    private fun drawCameraTextureAcrossViewport() {
        GLES20.glUseProgram(cameraBackgroundProgramId)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + CAMERA_TEXTURE_UNIT_INDEX)
        GLES20.glBindTexture(GL_TEXTURE_EXTERNAL_OES, cameraTextureId)
        GLES20.glUniform1i(cameraImageSamplerUniformLocation, CAMERA_TEXTURE_UNIT_INDEX)

        fullScreenQuadClipSpaceCoordinates.rewind()
        cameraImageTextureUvCoordinates.rewind()
        GLES20.glVertexAttribPointer(
            clipSpacePositionAttributeLocation,
            COORDINATES_PER_QUAD_VERTEX,
            GLES20.GL_FLOAT,
            false,
            0,
            fullScreenQuadClipSpaceCoordinates,
        )
        GLES20.glVertexAttribPointer(
            cameraTextureUvAttributeLocation,
            COORDINATES_PER_QUAD_VERTEX,
            GLES20.GL_FLOAT,
            false,
            0,
            cameraImageTextureUvCoordinates,
        )
        GLES20.glEnableVertexAttribArray(clipSpacePositionAttributeLocation)
        GLES20.glEnableVertexAttribArray(cameraTextureUvAttributeLocation)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, FULL_SCREEN_QUAD_VERTEX_COUNT)
        GLES20.glDisableVertexAttribArray(clipSpacePositionAttributeLocation)
        GLES20.glDisableVertexAttribArray(cameraTextureUvAttributeLocation)
    }

    private fun linkCameraBackgroundProgram(): Int {
        val vertexShaderId = compileGlesShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER_SOURCE)
        val fragmentShaderId = compileGlesShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER_SOURCE)
        val programId = GLES20.glCreateProgram()
        GLES20.glAttachShader(programId, vertexShaderId)
        GLES20.glAttachShader(programId, fragmentShaderId)
        GLES20.glLinkProgram(programId)
        GLES20.glDeleteShader(vertexShaderId)
        GLES20.glDeleteShader(fragmentShaderId)

        val programLinkStatus = IntArray(1)
        GLES20.glGetProgramiv(programId, GLES20.GL_LINK_STATUS, programLinkStatus, 0)
        check(programLinkStatus[0] == GLES20.GL_TRUE) { GLES20.glGetProgramInfoLog(programId) }
        return programId
    }

    private fun compileGlesShader(glesShaderType: Int, shaderSource: String): Int {
        val shaderId = GLES20.glCreateShader(glesShaderType)
        GLES20.glShaderSource(shaderId, shaderSource)
        GLES20.glCompileShader(shaderId)

        val shaderCompileStatus = IntArray(1)
        GLES20.glGetShaderiv(shaderId, GLES20.GL_COMPILE_STATUS, shaderCompileStatus, 0)
        check(shaderCompileStatus[0] == GLES20.GL_TRUE) { GLES20.glGetShaderInfoLog(shaderId) }
        return shaderId
    }

    private companion object {
        const val FULL_SCREEN_QUAD_VERTEX_COUNT = 4
        const val COORDINATES_PER_QUAD_VERTEX = 2
        const val QUAD_COORDINATE_BUFFER_SIZE_BYTES =
            FULL_SCREEN_QUAD_VERTEX_COUNT * COORDINATES_PER_QUAD_VERTEX * Float.SIZE_BYTES
        const val CAMERA_TEXTURE_UNIT_INDEX = 0

        const val VERTEX_SHADER_SOURCE = """
            attribute vec2 clipSpacePosition;
            attribute vec2 cameraTextureUv;
            varying mediump vec2 interpolatedCameraTextureUv;

            void main() {
                gl_Position = vec4(clipSpacePosition, 0.0, 1.0);
                interpolatedCameraTextureUv = cameraTextureUv;
            }
        """

        const val FRAGMENT_SHADER_SOURCE = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES cameraImageSampler;
            varying mediump vec2 interpolatedCameraTextureUv;

            void main() {
                gl_FragColor = texture2D(cameraImageSampler, interpolatedCameraTextureUv);
            }
        """
    }
}
