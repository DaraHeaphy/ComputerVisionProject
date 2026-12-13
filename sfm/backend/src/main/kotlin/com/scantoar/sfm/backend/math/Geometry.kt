package com.scantoar.sfm.backend.math

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** An immutable 3D vector of doubles with the usual arithmetic. */
data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)

    operator fun minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)

    operator fun times(scale: Double) = Vec3(x * scale, y * scale, z * scale)

    operator fun unaryMinus() = Vec3(-x, -y, -z)

    /** The dot product. */
    infix fun dot(other: Vec3) = x * other.x + y * other.y + z * other.z

    /** The cross product, following the right-hand rule. */
    infix fun cross(other: Vec3) = Vec3(
        y * other.z - z * other.y,
        z * other.x - x * other.z,
        x * other.y - y * other.x,
    )

    /** The Euclidean length. */
    fun length() = sqrt(this dot this)

    /** This vector scaled to unit length. */
    fun normalized(): Vec3 = this * (1.0 / length())

    /** True if no component is NaN or infinite. */
    fun isFinite() = x.isFinite() && y.isFinite() && z.isFinite()

    companion object {
        val ZERO = Vec3(0.0, 0.0, 0.0)
    }
}

/** An immutable 3x3 matrix of doubles, stored row-major. */
class Mat3(private val rowMajor: DoubleArray) {
    init {
        require(rowMajor.size == 9) { "Mat3 needs 9 values" }
    }

    /** The entry at [row], [col]. */
    operator fun get(row: Int, col: Int) = rowMajor[row * 3 + col]

    operator fun times(other: Mat3): Mat3 {
        val product = DoubleArray(9)
        for (row in 0 until 3) {
            for (col in 0 until 3) {
                product[row * 3 + col] = (0 until 3).sumOf { k -> this[row, k] * other[k, col] }
            }
        }
        return Mat3(product)
    }

    operator fun times(v: Vec3) = Vec3(
        this[0, 0] * v.x + this[0, 1] * v.y + this[0, 2] * v.z,
        this[1, 0] * v.x + this[1, 1] * v.y + this[1, 2] * v.z,
        this[2, 0] * v.x + this[2, 1] * v.y + this[2, 2] * v.z,
    )

    /** The transpose; for a rotation matrix this is also its inverse. */
    fun transpose() = Mat3(DoubleArray(9) { rowMajor[(it % 3) * 3 + it / 3] })

    /** The determinant, expanded along the first row. */
    fun determinant(): Double =
        this[0, 0] * (this[1, 1] * this[2, 2] - this[1, 2] * this[2, 1]) -
            this[0, 1] * (this[1, 0] * this[2, 2] - this[1, 2] * this[2, 0]) +
            this[0, 2] * (this[1, 0] * this[2, 1] - this[1, 1] * this[2, 0])

    /** A copy of the nine entries in row-major order. */
    fun toRowMajor(): DoubleArray = rowMajor.copyOf()

    companion object {
        val IDENTITY = Mat3(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0))

        /** A diagonal matrix with [a], [b] and [c] on the diagonal. */
        fun diagonal(a: Double, b: Double, c: Double) = Mat3(doubleArrayOf(a, 0.0, 0.0, 0.0, b, 0.0, 0.0, 0.0, c))

        /** A matrix whose columns are the given axes. */
        fun fromColumns(xAxis: Vec3, yAxis: Vec3, zAxis: Vec3) = Mat3(
            doubleArrayOf(xAxis.x, yAxis.x, zAxis.x, xAxis.y, yAxis.y, zAxis.y, xAxis.z, yAxis.z, zAxis.z),
        )

        /** The rotation by [angleRadians] about [axis], using Rodrigues' rotation formula. */
        fun rotationAbout(axis: Vec3, angleRadians: Double): Mat3 {
            val a = axis.normalized()
            val c = cos(angleRadians)
            val s = sin(angleRadians)
            val t = 1 - c
            return Mat3(
                doubleArrayOf(
                    t * a.x * a.x + c, t * a.x * a.y - s * a.z, t * a.x * a.z + s * a.y,
                    t * a.x * a.y + s * a.z, t * a.y * a.y + c, t * a.y * a.z - s * a.x,
                    t * a.x * a.z - s * a.y, t * a.y * a.z + s * a.x, t * a.z * a.z + c,
                ),
            )
        }
    }
}

/**
 * A rotation followed by a translation: p' = rotation * p + translation.
 * Variables holding one are named bFromA: it maps points from frame a into frame b.
 */
class RigidTransform(val rotation: Mat3, val translation: Vec3) {
    /** Maps [point] from the source frame into the target frame. */
    fun transform(point: Vec3): Vec3 = rotation * point + translation

    /** The transform that undoes this one: aFromB for a bFromA. */
    fun inverse(): RigidTransform {
        val inverseRotation = rotation.transpose()
        return RigidTransform(inverseRotation, -(inverseRotation * translation))
    }

    /** Composes two transforms: cFromA = cFromB.afterApplying(bFromA). */
    fun afterApplying(inner: RigidTransform) =
        RigidTransform(rotation * inner.rotation, rotation * inner.translation + translation)

    /** This transform as a 4x4 column-major matrix, the layout used by the shared contracts and OpenGL. */
    fun toColumnMajor(): FloatArray {
        val matrix = FloatArray(16)
        for (row in 0 until 3) {
            for (col in 0 until 3) matrix[col * 4 + row] = rotation[row, col].toFloat()
        }
        matrix[12] = translation.x.toFloat()
        matrix[13] = translation.y.toFloat()
        matrix[14] = translation.z.toFloat()
        matrix[15] = 1f
        return matrix
    }

    companion object {
        val IDENTITY = RigidTransform(Mat3.IDENTITY, Vec3.ZERO)

        /** Reads the rotation and translation from a 4x4 column-major matrix, ignoring its bottom row. */
        fun fromColumnMajor(matrix: FloatArray): RigidTransform {
            require(matrix.size == 16) { "Expected a 4x4 matrix, got ${matrix.size} values" }
            val rotation = DoubleArray(9)
            for (row in 0 until 3) {
                for (col in 0 until 3) rotation[row * 3 + col] = matrix[col * 4 + row].toDouble()
            }
            val translation = Vec3(matrix[12].toDouble(), matrix[13].toDouble(), matrix[14].toDouble())
            return RigidTransform(Mat3(rotation), translation)
        }
    }
}
