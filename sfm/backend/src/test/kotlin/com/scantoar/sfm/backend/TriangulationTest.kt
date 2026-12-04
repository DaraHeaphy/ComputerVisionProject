package com.scantoar.sfm.backend

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.fixtures.SyntheticScene
import com.scantoar.sfm.backend.math.Rigid
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.Intrinsics
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TriangulationTest {
    private val config = SfmConfig()
    private val k = Intrinsics(300f, 300f, 160f, 120f, 320, 240)

    @BeforeTest
    fun load() = OpenCvTestSupport.load()

    private fun camAt(x: Double) = PosedCamera(k, Rigid(com.scantoar.sfm.backend.math.Mat3.IDENTITY, Vec3(-x, 0.0, 0.0)))

    private fun view(i: Int, cam: PosedCamera, p: Vec3) = View(i, cam, cam.project(p)!!)

    @Test
    fun `recovers every synthetic point exactly from the true cameras`() {
        val scene = SyntheticScene.build()
        val cams = scene.trueCameras()
        val tracks = TrackBuilder.build(scene.keyframes, scene.pairs)
        for (t in tracks) {
            val views = t.observations.map { View(it.keyframe, cams[it.keyframe], it.pixel) }
            val p = Triangulation.triangulate(views)!!
            assertTrue((p - scene.worldPoints[t.id]).norm() < 1e-4, "track ${t.id} off by ${(p - scene.worldPoints[t.id]).norm()}")
        }
    }

    @Test
    fun `accepts a well-conditioned point`() {
        val p = Vec3(0.05, 0.02, 1.0)
        val views = listOf(view(0, camAt(0.0), p), view(1, camAt(0.2), p))
        val mp = Triangulation.triangulateRobust(1, views, config)
        assertNotNull(mp)
        assertTrue((mp.position - p).norm() < 1e-9)
    }

    @Test
    fun `rejects points behind a camera`() {
        val behind = Vec3(0.0, 0.0, -1.0)
        val views = listOf(View(0, camAt(0.0), Pixel(160.0, 120.0)), View(1, camAt(0.2), Pixel(100.0, 120.0)))
        assertFalse(PointFilter.accepts(behind, views, config))
    }

    @Test
    fun `rejects points with too small a triangulation angle`() {
        val p = Vec3(0.0, 0.0, 2.0)
        val views = listOf(view(0, camAt(0.0), p), view(1, camAt(0.02), p)) // about 0.6 degrees
        assertTrue(PointFilter.maxTriangulationAngleDeg(views) < 2.0)
        assertNull(Triangulation.triangulateRobust(1, views, config))
    }

    @Test
    fun `rejects the degenerate solution when cameras share a centre`() {
        // Rotation-only capture: DLT returns the shared centre, which must not pass the angle check.
        val p = Vec3(0.1, 0.0, 1.0)
        val turned = { yaw: Double ->
            PosedCamera(k, Rigid(com.scantoar.sfm.backend.math.Mat3.rotation(Vec3(0.0, 1.0, 0.0), yaw), Vec3(1e-8 * yaw, 0.0, 0.0)))
        }
        val views = listOf(0.0, 0.05, 0.1).mapIndexed { i, yaw -> view(i, turned(yaw), p) }
        assertTrue(PointFilter.maxTriangulationAngleDeg(views) < 1e-3)
        assertNull(Triangulation.triangulateRobust(1, views, config))
    }

    @Test
    fun `rejects points that reproject too far from an observation`() {
        val p = Vec3(0.05, 0.02, 1.0)
        val good = view(0, camAt(0.0), p)
        val bad = View(1, camAt(0.2), Pixel(good.pixel.u + 10, good.pixel.v))
        assertFalse(PointFilter.accepts(p, listOf(good, bad), config))
    }

    @Test
    fun `robust triangulation drops a single outlier view`() {
        val p = Vec3(0.05, 0.02, 1.0)
        val views = listOf(
            view(0, camAt(0.0), p), view(1, camAt(0.1), p), view(2, camAt(0.2), p),
            View(3, camAt(0.3), Pixel(10.0, 10.0)),
        )
        val mp = Triangulation.triangulateRobust(1, views, config)!!
        assertEquals(listOf(0, 1, 2), mp.views.map { it.keyframe })
        assertTrue((mp.position - p).norm() < 1e-6)
    }
}
