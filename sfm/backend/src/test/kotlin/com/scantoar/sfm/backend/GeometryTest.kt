package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.Mat3
import com.scantoar.sfm.backend.math.RigidTransform
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.Intrinsics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GeometryTest {

    @Test
    fun `poses round-trip through the shared column-major layout with translation in the last column`() {
        val pose = RigidTransform(Mat3.rotationAbout(Vec3(1.0, 2.0, 0.5), 0.7), Vec3(0.3, -1.2, 2.0))
        val matrix = pose.toColumnMajor()
        assertEquals(listOf(0.3f, -1.2f, 2.0f, 1f), listOf(matrix[12], matrix[13], matrix[14], matrix[15]))

        val point = Vec3(0.1, 0.2, 0.3)
        assertTrue((RigidTransform.fromColumnMajor(matrix).transform(point) - pose.transform(point)).length() < 1e-6)
    }

    @Test
    fun `projection follows the pinhole model and rejects points behind the camera`() {
        val camera = PosedCamera(Intrinsics(100f, 120f, 50f, 40f, 100, 80), RigidTransform.IDENTITY)
        val pixel = camera.projectOrNullIfBehind(Vec3(0.2, -0.1, 2.0))!!
        assertEquals(50 + 100 * 0.1, pixel.u, 1e-9)
        assertEquals(40 - 120 * 0.05, pixel.v, 1e-9)
        assertNull(camera.projectOrNullIfBehind(Vec3(0.0, 0.0, -1.0)))
    }
}
