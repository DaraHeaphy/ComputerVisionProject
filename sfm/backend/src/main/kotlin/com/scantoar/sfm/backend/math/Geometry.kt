package com.scantoar.sfm.backend.math

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// immutable 3d vector in double precision
data class Vec3(val x: Double, val y: Double, val z: Double) {
    // adds two vectors
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)

    // subtracts two vectors
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)

    // scales the vector
    operator fun times(s: Double) = Vec3(x * s, y * s, z * s)

    // negates the vector
    operator fun unaryMinus() = Vec3(-x, -y, -z)

    // dot product
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z

    // cross product
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)

    // euclidean length
    fun norm() = sqrt(this dot this)

    // unit vector in the same direction
    fun normalized(): Vec3 = this * (1.0 / norm())

    // true when no component is nan or infinite
    fun isFinite() = x.isFinite() && y.isFinite() && z.isFinite()

    companion object {
        val ZERO = Vec3(0.0, 0.0, 0.0)
    }
}

// 3x3 matrix stored row-major
class Mat3(private val m: DoubleArray) {
    init {
        require(m.size == 9) { "Mat3 needs 9 values" }
    }

    // element at row and column
    operator fun get(row: Int, col: Int) = m[row * 3 + col]

    // matrix product
    operator fun times(o: Mat3): Mat3 {
        val r = DoubleArray(9)
        for (i in 0 until 3) {
            for (j in 0 until 3) {
                var s = 0.0
                for (k in 0 until 3) s += this[i, k] * o[k, j]
                r[i * 3 + j] = s
            }
        }
        return Mat3(r)
    }

    // matrix times vector
    operator fun times(v: Vec3) = Vec3(
        this[0, 0] * v.x + this[0, 1] * v.y + this[0, 2] * v.z,
        this[1, 0] * v.x + this[1, 1] * v.y + this[1, 2] * v.z,
        this[2, 0] * v.x + this[2, 1] * v.y + this[2, 2] * v.z,
    )

    // scales every element
    operator fun times(s: Double) = Mat3(DoubleArray(9) { m[it] * s })

    // transposed copy
    fun transpose() = Mat3(DoubleArray(9) { m[(it % 3) * 3 + it / 3] })

    // determinant
    fun determinant(): Double =
        this[0, 0] * (this[1, 1] * this[2, 2] - this[1, 2] * this[2, 1]) -
            this[0, 1] * (this[1, 0] * this[2, 2] - this[1, 2] * this[2, 0]) +
            this[0, 2] * (this[1, 0] * this[2, 1] - this[1, 1] * this[2, 0])

    // copy of the row-major values
    fun toRowMajor(): DoubleArray = m.copyOf()

    companion object {
        val IDENTITY = Mat3(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0))

        // builds a matrix from three column vectors
        fun fromColumns(c0: Vec3, c1: Vec3, c2: Vec3) = Mat3(
            doubleArrayOf(c0.x, c1.x, c2.x, c0.y, c1.y, c2.y, c0.z, c1.z, c2.z),
        )

        // rotation by an angle about an axis (rodrigues formula)
        fun rotation(axis: Vec3, angleRad: Double): Mat3 {
            val a = axis.normalized()
            val c = cos(angleRad)
            val s = sin(angleRad)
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

// rigid transform p_b = r * p_a + t, named bFromA (e.g. cameraFromWorld)
class Rigid(val r: Mat3, val t: Vec3) {
    // transforms a point
    fun apply(p: Vec3): Vec3 = r * p + t

    // inverse transform
    fun inverse(): Rigid {
        val rt = r.transpose()
        return Rigid(rt, -(rt * t))
    }

    // applies other first, then this
    fun compose(other: Rigid) = Rigid(r * other.r, r * other.t + t)

    // 4x4 column-major float array as used by the contracts and opengl
    fun toColumnMajor(): FloatArray {
        val out = FloatArray(16)
        for (row in 0 until 3) {
            for (col in 0 until 3) out[col * 4 + row] = r[row, col].toFloat()
        }
        out[12] = t.x.toFloat()
        out[13] = t.y.toFloat()
        out[14] = t.z.toFloat()
        out[15] = 1f
        return out
    }

    companion object {
        val IDENTITY = Rigid(Mat3.IDENTITY, Vec3.ZERO)

        // reads a 4x4 column-major rigid transform
        fun fromColumnMajor(m: FloatArray): Rigid {
            require(m.size == 16) { "Expected a 4x4 matrix, got ${m.size} values" }
            val r = DoubleArray(9)
            for (row in 0 until 3) {
                for (col in 0 until 3) r[row * 3 + col] = m[col * 4 + row].toDouble()
            }
            return Rigid(Mat3(r), Vec3(m[12].toDouble(), m[13].toDouble(), m[14].toDouble()))
        }
    }
}
