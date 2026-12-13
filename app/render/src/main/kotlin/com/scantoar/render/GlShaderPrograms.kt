package com.scantoar.render

import android.opengl.GLES20 as Gl

/** Compiles and links GLSL shader programs. */
internal object GlShaderPrograms {
    /**
     * Compiles both shaders, links them into a program and deletes the shader objects.
     *
     * @return the program id.
     * @throws IllegalStateException with OpenGL's info log if compiling or linking fails.
     */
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

    /** Compiles one shader of [shaderType]; throws with the compiler log on failure. */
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
