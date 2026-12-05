package com.scantoar.fusion

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.fixtures.SyntheticScene
import com.scantoar.sfm.backend.SfmBackend
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.ScanVolume
import kotlin.math.abs
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ModelAssemblerTest {
    @BeforeTest
    fun load() = OpenCvTestSupport.load()

    private val scene = SyntheticScene.build()
    private val sparse by lazy { SfmBackend().reconstruct(scene.keyframes, scene.pairs) }

    @Test
    fun `points are expressed in the object frame with origin at bottom centre`() {
        val pts = ModelAssembler().assemble(sparse, scene.volume)
        assertTrue(pts.size > 300)
        val half = scene.config.boxSize / 2
        var boxPoints = 0
        for (i in 0 until pts.size) {
            val x = pts.positions[3 * i].toDouble()
            val y = pts.positions[3 * i + 1].toDouble()
            val z = pts.positions[3 * i + 2].toDouble()
            assertTrue(y >= -1e-6 && y <= 0.4 + 1e-6)
            if (y > 0.005) {
                // Above the table only box points remain, inside the 0.2 m box.
                assertTrue(abs(x) <= half + 1e-3 && abs(z) <= half + 1e-3 && y <= scene.config.boxSize + 1e-3)
                boxPoints++
            }
        }
        assertTrue(boxPoints > 300)
    }

    @Test
    fun `points outside the scan volume are discarded`() {
        val small = ScanVolume(scene.volume.worldFromObject, floatArrayOf(0.1f, 0.4f, 0.1f))
        val pts = ModelAssembler().assemble(sparse, small)
        val all = ModelAssembler().assemble(sparse, scene.volume)
        assertTrue(pts.size in 1 until all.size)
        for (i in 0 until pts.size) {
            assertTrue(abs(pts.positions[3 * i]) <= 0.05f + 1e-6f && abs(pts.positions[3 * i + 2]) <= 0.05f + 1e-6f)
        }
    }

    @Test
    fun `colour is sampled from the first observing keyframe`() {
        val pts = ModelAssembler().assemble(sparse, scene.volume)
        val crop = VolumeCrop(scene.volume)
        var matched = 0
        for (i in 0 until pts.size) {
            val local = Vec3(pts.positions[3 * i].toDouble(), pts.positions[3 * i + 1].toDouble(), pts.positions[3 * i + 2].toDouble())
            val nearest = scene.worldPoints.indices.minBy { (crop.objectFromWorld.apply(scene.worldPoints[it]) - local).norm() }
            val expected = scene.pointColors[nearest]
            if ((0 until 3).all { abs(pts.colors[3 * i + it] * 255 - expected[it]) < 1.5 }) matched++
        }
        // A few points share a pixel with a neighbour in the synthetic images.
        assertTrue(matched > 0.9 * pts.size, "only $matched of ${pts.size} colours match")
    }

    @Test
    fun `support plane tolerance is respected`() {
        val crop = VolumeCrop(scene.volume, belowPlaneToleranceMetres = 0.005)
        assertTrue(crop.contains(Vec3(0.0, -0.004, 0.0)))
        assertFalse(crop.contains(Vec3(0.0, -0.006, 0.0)))
        assertFalse(VolumeCrop(scene.volume).contains(Vec3(0.0, -0.001, 0.0)))
    }

    @Test
    fun `rejects a volume without positive dimensions`() {
        assertFailsWith<IllegalArgumentException> { VolumeCrop(ScanVolume(scene.volume.worldFromObject, floatArrayOf(0f, 1f, 1f))) }
    }

    @Test
    fun `colour sampling clamps to the image`() {
        val kf = scene.keyframes[0]
        assertEquals(3, ModelAssembler.sampleColor(kf, com.scantoar.sfm.backend.Pixel(-10.0, 1e6)).size)
    }
}
