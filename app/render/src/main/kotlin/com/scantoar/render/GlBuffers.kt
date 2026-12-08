package com.scantoar.render

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Copies [values] into a buffer that OpenGL can read.
 *
 * Why not just pass the FloatArray? A Kotlin array lives on the Java heap, and the
 * garbage collector may move it around at any time. OpenGL is native (C) code and
 * needs memory that stays put, so we allocate a "direct" buffer outside the heap.
 *
 * nativeOrder() stores each float with the phone CPU's own byte order (little-endian
 * on every Android phone), which is the order the GPU driver expects.
 *
 * rewind() moves the buffer's read position back to 0 after put() advanced it to the
 * end; otherwise OpenGL would start reading at the end and see nothing.
 */
internal fun directFloats(values: FloatArray): FloatBuffer {
    val bytesPerFloat = 4
    val buffer = ByteBuffer.allocateDirect(values.size * bytesPerFloat)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    buffer.put(values)
    buffer.rewind()
    return buffer
}
