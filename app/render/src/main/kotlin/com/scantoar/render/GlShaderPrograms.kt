package com.scantoar.render

import android.opengl.GLES20 as Gl
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

internal object GlShaderPrograms {
    fun compileAndLinkShaderProgram(vertexShaderSource: String, fragmentShaderSource: String): Int {
        val vertexShader = compileShader(Gl.GL_VERTEX_SHADER, vertexShaderSource)
        val fragmentShader = compileShader(Gl.GL_FRAGMENT_SHADER, fragmentShaderSource)
        val shaderProgram = Gl.glCreateProgram()
        Gl.glAttachShader(shaderProgram, vertexShader)
        Gl.glAttachShader(shaderProgram, fragmentShader)
        Gl.glLinkProgram(shaderProgram)
        Gl.glDeleteShader(vertexShader)
        Gl.glDeleteShader(fragmentShader)

        val linkStatus = IntArray(1)
        Gl.glGetProgramiv(shaderProgram, Gl.GL_LINK_STATUS, linkStatus, 0)
        check(linkStatus[0] == Gl.GL_TRUE) { Gl.glGetProgramInfoLog(shaderProgram) }
        return shaderProgram
    }

    private fun compileShader(shaderType: Int, shaderSource: String): Int {
        val shader = Gl.glCreateShader(shaderType)
        Gl.glShaderSource(shader, shaderSource)
        Gl.glCompileShader(shader)

        val compileStatus = IntArray(1)
        Gl.glGetShaderiv(shader, Gl.GL_COMPILE_STATUS, compileStatus, 0)
        check(compileStatus[0] == Gl.GL_TRUE) { Gl.glGetShaderInfoLog(shader) }
        return shader
    }
}

// OpenGL reads from native memory the garbage collector cannot move, so Kotlin arrays must be copied first.
internal fun copyIntoNativeOrderFloatBuffer(floatValues: FloatArray): FloatBuffer {
    val nativeFloatBuffer =
        ByteBuffer.allocateDirect(floatValues.size * Float.SIZE_BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer()
    nativeFloatBuffer.put(floatValues)
    nativeFloatBuffer.rewind()
    return nativeFloatBuffer
}

/** Runs [drawCalls] with depth testing on and the given depth writing, then puts both settings back as they were. */
internal inline fun drawWithDepthTestThenRestorePreviousDepthState(writeDepth: Boolean, drawCalls: () -> Unit) {
    val depthTestWasEnabled = Gl.glIsEnabled(Gl.GL_DEPTH_TEST)
    val previousDepthWriteMask = BooleanArray(1)
    Gl.glGetBooleanv(Gl.GL_DEPTH_WRITEMASK, previousDepthWriteMask, 0)

    Gl.glEnable(Gl.GL_DEPTH_TEST)
    Gl.glDepthMask(writeDepth)
    drawCalls()

    Gl.glDepthMask(previousDepthWriteMask[0])
    if (!depthTestWasEnabled) Gl.glDisable(Gl.GL_DEPTH_TEST)
}
