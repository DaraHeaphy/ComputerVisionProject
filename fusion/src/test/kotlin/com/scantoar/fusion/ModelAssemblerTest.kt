package com.scantoar.fusion

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.fixtures.SyntheticScene
import com.scantoar.sfm.backend.SfmBackend
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.ScanVolume
import kotlin.math.abs
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ModelAssemblerTest {
    private val scene = SyntheticScene.build()
    private val sparse by lazy { SfmBackend().reconstruct(scene.keyframes, scene.pairs) }

    @BeforeTest
    fun loadOpenCv() = OpenCvTestSupport.load()

    @Test
    fun `model sits in the object frame with its origin at the bottom centre`() {
        val model = ModelAssembler().cropAndColourSparsePoints(sparse, scene.volume)
        assertTrue(model.size > 300)
        val distances = SceneSurfaces.distancesToSurface(scene, model)
        assertTrue(distances.max() < 1e-3, "furthest point ${distances.max()} m from the true surface")
    }

    @Test
    fun `points outside the scan volume are discarded`() {
        val narrow = ScanVolume(scene.volume.worldFromObject, floatArrayOf(0.1f, 0.4f, 0.1f))
        val cropped = ModelAssembler().cropAndColourSparsePoints(sparse, narrow)
        val full = ModelAssembler().cropAndColourSparsePoints(sparse, scene.volume)
        assertTrue(cropped.size in 1 until full.size)
        for (i in 0 until cropped.size) {
            assertTrue(abs(cropped.positions[3 * i]) <= 0.05f + 1e-6f && abs(cropped.positions[3 * i + 2]) <= 0.05f + 1e-6f)
        }
    }

    @Test
    fun `points take the colour of the surface they came from`() {
        val model = ModelAssembler().cropAndColourSparsePoints(sparse, scene.volume)
        val objectFromWorld = VolumeCrop(scene.volume).objectFromWorld
        val trueObjectPoints = scene.worldPoints.map(objectFromWorld::transform)
        val matching = (0 until model.size).count { i ->
            val position = Vec3(model.positions[3 * i].toDouble(), model.positions[3 * i + 1].toDouble(), model.positions[3 * i + 2].toDouble())
            val trueColour = scene.pointColorsRgb255[trueObjectPoints.indices.minBy { (trueObjectPoints[it] - position).length() }]
            (0 until 3).all { abs(model.colors[3 * i + it] * 255 - trueColour[it]) < 1.5 }
        }
        // a few points share a pixel with a neighbour in the synthetic images
        assertTrue(matching > 0.9 * model.size, "only $matching of ${model.size} colours match")
    }

    @Test
    fun `support plane tolerance lets points just below the table through`() {
        val tolerant = VolumeCrop(scene.volume, belowPlaneToleranceMetres = 0.005)
        assertTrue(tolerant.containsObjectFramePoint(Vec3(0.0, -0.004, 0.0)))
        assertFalse(tolerant.containsObjectFramePoint(Vec3(0.0, -0.006, 0.0)))
        assertFalse(VolumeCrop(scene.volume).containsObjectFramePoint(Vec3(0.0, -0.001, 0.0)))
    }

    @Test
    fun `rejects a volume without positive dimensions`() {
        assertFailsWith<IllegalArgumentException> { VolumeCrop(ScanVolume(scene.volume.worldFromObject, floatArrayOf(0f, 1f, 1f))) }
    }
}
