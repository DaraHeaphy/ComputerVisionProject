package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.Mat3
import com.scantoar.sfm.backend.math.Rigid
import com.scantoar.sfm.backend.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GeometryTest {
    private val pose = Rigid(Mat3.rotation(Vec3(1.0, 2.0, 0.5), 0.7), Vec3(0.3, -1.2, 2.0))

    @Test
    fun `column-major round trip preserves the transform`() {
        val back = Rigid.fromColumnMajor(pose.toColumnMajor())
        val p = Vec3(0.1, 0.2, 0.3)
        assertTrue((back.apply(p) - pose.apply(p)).norm() < 1e-6)
    }

    @Test
    fun `column-major layout puts translation in the last column`() {
        val m = Rigid(Mat3.IDENTITY, Vec3(1.0, 2.0, 3.0)).toColumnMajor()
        assertEquals(listOf(1f, 2f, 3f, 1f), listOf(m[12], m[13], m[14], m[15]))
    }

    @Test
    fun `inverse undoes the transform`() {
        val p = Vec3(-0.4, 0.9, 1.7)
        assertTrue((pose.inverse().apply(pose.apply(p)) - p).norm() < 1e-12)
        assertTrue((pose.compose(pose.inverse()).t).norm() < 1e-12)
    }

    @Test
    fun `rotation matrices are proper`() {
        val r = Mat3.rotation(Vec3(0.0, 1.0, 0.0), 1.1)
        assertEquals(1.0, r.determinant(), 1e-12)
        val rtR = r.transpose() * r
        for (i in 0 until 3) for (j in 0 until 3) assertEquals(if (i == j) 1.0 else 0.0, rtR[i, j], 1e-12)
    }

    @Test
    fun `projection follows the pinhole model and rejects points behind the camera`() {
        val k = com.scantoar.shared.Intrinsics(100f, 120f, 50f, 40f, 100, 80)
        val cam = PosedCamera(k, Rigid.IDENTITY)
        val px = cam.project(Vec3(0.2, -0.1, 2.0))!!
        assertEquals(50 + 100 * 0.1, px.u, 1e-9)
        assertEquals(40 - 120 * 0.05, px.v, 1e-9)
        assertNull(cam.project(Vec3(0.0, 0.0, -1.0)))
    }
}
