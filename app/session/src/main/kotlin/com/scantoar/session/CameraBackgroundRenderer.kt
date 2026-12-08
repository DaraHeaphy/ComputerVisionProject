package com.scantoar.session

import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES20 as Gl
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class CameraBackgroundRenderer {
    private val screenVertices = ByteBuffer.allocateDirect(8 * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            rewind()
        }
    private val textureCoordinates = ByteBuffer.allocateDirect(8 * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    private var shaderProgram = 0
    private var screenPositionAttribute = 0
    private var textureCoordinateAttribute = 0
    private var cameraTextureUniform = 0
    private var textureCoordinatesReady = false

    var cameraTextureId = 0
        private set

    fun initialize() {
        val textureIds = IntArray(1)
        Gl.glGenTextures(1, textureIds, 0)
        cameraTextureId = textureIds.single()
        Gl.glBindTexture(GL_TEXTURE_EXTERNAL_OES, cameraTextureId)
        Gl.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, Gl.GL_TEXTURE_MIN_FILTER, Gl.GL_LINEAR)
        Gl.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, Gl.GL_TEXTURE_MAG_FILTER, Gl.GL_LINEAR)
        Gl.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, Gl.GL_TEXTURE_WRAP_S, Gl.GL_CLAMP_TO_EDGE)
        Gl.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, Gl.GL_TEXTURE_WRAP_T, Gl.GL_CLAMP_TO_EDGE)

        shaderProgram = createShaderProgram()
        screenPositionAttribute = Gl.glGetAttribLocation(shaderProgram, "screenPosition")
        textureCoordinateAttribute = Gl.glGetAttribLocation(shaderProgram, "textureCoordinate")
        cameraTextureUniform = Gl.glGetUniformLocation(shaderProgram, "cameraTexture")
        textureCoordinatesReady = false
    }

    fun draw(frame: Frame) {
        if (!textureCoordinatesReady || frame.hasDisplayGeometryChanged()) {
            screenVertices.rewind()
            textureCoordinates.rewind()
            frame.transformCoordinates2d(
                Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,
                screenVertices,
                Coordinates2d.TEXTURE_NORMALIZED,
                textureCoordinates,
            )
            textureCoordinatesReady = true
        }

        Gl.glUseProgram(shaderProgram)
        Gl.glActiveTexture(Gl.GL_TEXTURE0)
        Gl.glBindTexture(GL_TEXTURE_EXTERNAL_OES, cameraTextureId)
        Gl.glUniform1i(cameraTextureUniform, 0)

        screenVertices.rewind()
        textureCoordinates.rewind()
        Gl.glVertexAttribPointer(screenPositionAttribute, 2, Gl.GL_FLOAT, false, 0, screenVertices)
        Gl.glVertexAttribPointer(textureCoordinateAttribute, 2, Gl.GL_FLOAT, false, 0, textureCoordinates)
        Gl.glEnableVertexAttribArray(screenPositionAttribute)
        Gl.glEnableVertexAttribArray(textureCoordinateAttribute)
        Gl.glDrawArrays(Gl.GL_TRIANGLE_STRIP, 0, 4)
        Gl.glDisableVertexAttribArray(screenPositionAttribute)
        Gl.glDisableVertexAttribArray(textureCoordinateAttribute)
    }

    private fun createShaderProgram(): Int {
        val vertexShader = compileShader(Gl.GL_VERTEX_SHADER, VERTEX_SHADER_SOURCE)
        val fragmentShader = compileShader(Gl.GL_FRAGMENT_SHADER, FRAGMENT_SHADER_SOURCE)
        val program = Gl.glCreateProgram()
        Gl.glAttachShader(program, vertexShader)
        Gl.glAttachShader(program, fragmentShader)
        Gl.glLinkProgram(program)
        Gl.glDeleteShader(vertexShader)
        Gl.glDeleteShader(fragmentShader)

        val linkStatus = IntArray(1)
        Gl.glGetProgramiv(program, Gl.GL_LINK_STATUS, linkStatus, 0)
        check(linkStatus[0] == Gl.GL_TRUE) { Gl.glGetProgramInfoLog(program) }
        return program
    }

    private fun compileShader(shaderType: Int, source: String): Int {
        val shader = Gl.glCreateShader(shaderType)
        Gl.glShaderSource(shader, source)
        Gl.glCompileShader(shader)

        val compileStatus = IntArray(1)
        Gl.glGetShaderiv(shader, Gl.GL_COMPILE_STATUS, compileStatus, 0)
        check(compileStatus[0] == Gl.GL_TRUE) { Gl.glGetShaderInfoLog(shader) }
        return shader
    }

    private companion object {
        const val VERTEX_SHADER_SOURCE = """
            attribute vec2 screenPosition;
            attribute vec2 textureCoordinate;
            varying mediump vec2 cameraUv;

            void main() {
                gl_Position = vec4(screenPosition, 0.0, 1.0);
                cameraUv = textureCoordinate;
            }
        """

        const val FRAGMENT_SHADER_SOURCE = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES cameraTexture;
            varying mediump vec2 cameraUv;

            void main() {
                gl_FragColor = texture2D(cameraTexture, cameraUv);
            }
        """
    }
}
