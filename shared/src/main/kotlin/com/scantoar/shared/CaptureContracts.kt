package com.scantoar.shared

/** Pinhole camera intrinsics in pixels at the specified image resolution. */
data class Intrinsics(
    val fx: Float,
    val fy: Float,
    val cx: Float,
    val cy: Float,
    val width: Int,
    val height: Int,
)

/**
 * Raw depth and confidence in row-major order at [intrinsics]' resolution.
 * Treat [depthMm] and [confidence] as unsigned. Zero depth means no measurement.
 * The arrays must be treated as read-only after construction.
 */
class DepthFrame(
    val depthMm: ShortArray,
    val confidence: ByteArray,
    val intrinsics: Intrinsics,
)

/**
 * A captured view in sensor orientation. [gray] and [rgb] are packed row-major
 * luminance and RGB888 respectively, both at [intrinsics]' resolution.
 *
 * [arWorldFromCamera] is a column-major 4×4 transform from OpenCV camera axes
 * (right, down, forward) into AR world coordinates in metres.
 *
 * The arrays must be treated as read-only after construction.
 */
class Keyframe(
    val id: Int,
    val timestampNs: Long,
    val gray: ByteArray,
    val rgb: ByteArray,
    val intrinsics: Intrinsics,
    val arWorldFromCamera: FloatArray,
    val depth: DepthFrame? = null,
)
