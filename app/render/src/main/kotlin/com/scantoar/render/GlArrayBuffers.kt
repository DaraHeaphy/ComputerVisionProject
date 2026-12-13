package com.scantoar.render

import android.opengl.GLES20 as Gl
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Allocates a direct float buffer in the device's native byte order.
 * OpenGL reads from native memory the garbage collector cannot move, so Kotlin arrays must be copied into one first.
 */
internal fun allocateNativeOrderFloatBuffer(floatCount: Int): FloatBuffer =
    ByteBuffer.allocateDirect(floatCount * Float.SIZE_BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer()

/** Copies [floatValues] into a new native-order buffer, positioned at the start ready for OpenGL. */
internal fun copyIntoNativeOrderFloatBuffer(floatValues: FloatArray): FloatBuffer {
    val nativeFloatBuffer = allocateNativeOrderFloatBuffer(floatValues.size)
    nativeFloatBuffer.put(floatValues)
    nativeFloatBuffer.rewind()
    return nativeFloatBuffer
}

/** Creates [bufferCount] OpenGL buffer objects and returns their ids. Call on the GL thread. */
internal fun generateGlBufferIds(bufferCount: Int): IntArray {
    val bufferIds = IntArray(bufferCount)
    Gl.glGenBuffers(bufferCount, bufferIds, 0)
    return bufferIds
}

/** Uploads the remaining floats of [floatValues] into the GL array buffer [bufferId]. */
internal fun uploadFloatsToGlArrayBuffer(bufferId: Int, floatValues: FloatBuffer) {
    Gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, bufferId)
    Gl.glBufferData(Gl.GL_ARRAY_BUFFER, floatValues.remaining() * Float.SIZE_BYTES, floatValues, Gl.GL_STATIC_DRAW)
    Gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, 0)
}

/** Points the shader attribute at [attributeLocation] to tightly packed floats in [bufferId] and enables it. */
internal fun bindGlArrayBufferToVertexAttribute(bufferId: Int, attributeLocation: Int, floatsPerVertex: Int) {
    Gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, bufferId)
    Gl.glVertexAttribPointer(attributeLocation, floatsPerVertex, Gl.GL_FLOAT, false, 0, 0)
    Gl.glEnableVertexAttribArray(attributeLocation)
}

/** destination = projection x view x worldFromModel, all 4x4 column-major; [viewFromModelScratch] is overwritten. */
internal fun writeModelViewProjectionMatrix(
    destinationModelViewProjectionMatrix: FloatArray,
    projectionMatrix: FloatArray,
    viewMatrix: FloatArray,
    worldFromModelMatrix: FloatArray,
    viewFromModelScratch: FloatArray,
) {
    Matrix.multiplyMM(viewFromModelScratch, 0, viewMatrix, 0, worldFromModelMatrix, 0)
    Matrix.multiplyMM(destinationModelViewProjectionMatrix, 0, projectionMatrix, 0, viewFromModelScratch, 0)
}
