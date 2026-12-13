package com.scantoar.session

import android.opengl.GLES20

/** Compiles and links a GLSL program for the session renderers; throws with OpenGL's info log on failure. */
internal fun linkGlShaderProgram(vertexShaderSource: String, fragmentShaderSource: String): Int {
    val vertexShaderId = compileGlShader(GLES20.GL_VERTEX_SHADER, vertexShaderSource)
    val fragmentShaderId = compileGlShader(GLES20.GL_FRAGMENT_SHADER, fragmentShaderSource)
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

/** Compiles one shader; throws with the compiler log on failure. */
private fun compileGlShader(shaderType: Int, shaderSource: String): Int {
    val shaderId = GLES20.glCreateShader(shaderType)
    GLES20.glShaderSource(shaderId, shaderSource)
    GLES20.glCompileShader(shaderId)

    val shaderCompileStatus = IntArray(1)
    GLES20.glGetShaderiv(shaderId, GLES20.GL_COMPILE_STATUS, shaderCompileStatus, 0)
    check(shaderCompileStatus[0] == GLES20.GL_TRUE) { GLES20.glGetShaderInfoLog(shaderId) }
    return shaderId
}
