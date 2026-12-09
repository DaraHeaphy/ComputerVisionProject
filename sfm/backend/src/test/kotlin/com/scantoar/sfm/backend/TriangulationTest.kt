package com.scantoar.sfm.backend

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.fixtures.SyntheticScene
import com.scantoar.sfm.backend.math.Mat3
import com.scantoar.sfm.backend.math.RigidTransform
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.Intrinsics
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TriangulationTest {
    private val config = SfmConfig()
    private val intrinsics = Intrinsics(300f, 300f, 160f, 120f, 320, 240)
    private val point = Vec3(0.05, 0.02, 1.0)

    @BeforeTest
    fun loadOpenCv() = OpenCvTestSupport.load()

    private fun cameraAtX(x: Double) = PosedCamera(intrinsics, RigidTransform(Mat3.IDENTITY, Vec3(-x, 0.0, 0.0)))

    private fun exactView(index: Int, camera: PosedCamera, worldPoint: Vec3) =
        View(index, camera, camera.projectOrNullIfBehind(worldPoint)!!)

    @Test
    fun `recovers every synthetic point from the true cameras`() {
        val scene = SyntheticScene.build()
        val cameras = scene.trueCameras()
        for (track in TrackBuilder.buildTracks(scene.keyframes, scene.pairs)) {
            val views = track.observations.map { View(it.keyframeIndex, cameras[it.keyframeIndex], it.pixel) }
            val position = Triangulation.triangulateLinear(views)!!
            assertTrue((position - scene.worldPoints[track.id]).length() < 1e-4)
        }
    }

    @Test
    fun `drops a single outlier view and keeps the rest`() {
        val views = listOf(
            exactView(0, cameraAtX(0.0), point),
            exactView(1, cameraAtX(0.1), point),
            exactView(2, cameraAtX(0.2), point),
            View(3, cameraAtX(0.3), Pixel(10.0, 10.0)),
        )
        val triangulated = Triangulation.triangulateDroppingWorstViews(1, views, config)!!
        assertEquals(listOf(0, 1, 2), triangulated.views.map { it.keyframeIndex })
        assertTrue((triangulated.position - point).length() < 1e-6)
    }

    @Test
    fun `rejects points behind the cameras`() {
        val views = listOf(View(0, cameraAtX(0.0), Pixel(160.0, 120.0)), View(1, cameraAtX(0.2), Pixel(200.0, 120.0)))
        assertNull(Triangulation.triangulateDroppingWorstViews(1, views, config))
    }

    @Test
    fun `rejects points seen with too little parallax`() {
        val far = Vec3(0.0, 0.0, 2.0)
        val views = listOf(exactView(0, cameraAtX(0.0), far), exactView(1, cameraAtX(0.02), far))
        assertNull(Triangulation.triangulateDroppingWorstViews(1, views, config))
    }

    @Test
    fun `rejects the degenerate point when cameras only rotate about a shared centre`() {
        val rotatedOnTheSpot = { yaw: Double ->
            PosedCamera(intrinsics, RigidTransform(Mat3.rotationAbout(Vec3(0.0, 1.0, 0.0), yaw), Vec3(1e-8 * yaw, 0.0, 0.0)))
        }
        val views = listOf(0.0, 0.05, 0.1).mapIndexed { i, yaw -> exactView(i, rotatedOnTheSpot(yaw), Vec3(0.1, 0.0, 1.0)) }
        assertNull(Triangulation.triangulateDroppingWorstViews(1, views, config))
    }
}
